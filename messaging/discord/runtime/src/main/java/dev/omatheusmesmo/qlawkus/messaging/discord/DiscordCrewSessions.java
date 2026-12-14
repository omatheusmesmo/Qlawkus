package dev.omatheusmesmo.qlawkus.messaging.discord;

import dev.omatheusmesmo.qlawkus.session.CrewSessionId;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import discord4j.common.util.Snowflake;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.entity.channel.ThreadChannel;
import discord4j.core.spec.StartThreadFromMessageSpec;
import discord4j.core.spec.ThreadChannelEditSpec;
import discord4j.discordjson.json.MessageCreateRequest;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Guild crews: the channel holds an accented progress card, and a thread started from that message carries
 * worker updates. Direct messages keep a single card that is edited in place. A session outlives its crew, so a
 * question asked later in an archived thread is still answered there about that crew.
 *
 * <p>Where a crew's thread lives is recorded with the {@link SessionStore} as an ephemeral {@link SessionKind#CREW}
 * session named {@code qlawkus-crew-<crewId>}, bound to the parent channel and the thread, so it survives a
 * restart and is never dropped for being old. That session only records the place: the store never matches it
 * to a message, so the owner's question in the thread is still answered in the owner's conversation. A message
 * is mapped on the gateway thread, so the lookups answer from memory, which {@link #warm()} fills from the store
 * once at startup and every write updates first; they never read the store. The card message id stays in
 * memory only: after a restart the crew's card is no longer edited.
 */
@ApplicationScoped
public class DiscordCrewSessions {

    static final String PROVIDER = "discord";

    /**
     * Where a crew reports.
     *
     * @param parentChannelId the channel that holds the card
     * @param cardMessageId the card message, or {@code null} when it was not kept (after a restart)
     * @param threadId the thread started from the card, once it exists
     */
    record CrewPlace(String parentChannelId, String cardMessageId, Optional<String> threadId) {
    }

    private final SessionStore store;
    private final Map<String, CrewPlace> byCrew = new HashMap<>();
    private final Map<String, String> crewByThread = new HashMap<>();

    @Inject
    DiscordCrewSessions(SessionStore store) {
        this.store = store;
    }

    void onStart(@Observes StartupEvent event) {
        warm();
    }

    /** Loads the threads of the crews recorded by earlier runs; a store that cannot be read leaves the cache as it is. */
    void warm() {
        try {
            for (Session recorded : store.list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED)) {
                Optional<String> recordedCrew = CrewSessionId.crewIdOf(recorded.id());
                if (recorded.kind() != SessionKind.CREW || recordedCrew.isEmpty()) {
                    continue;
                }
                String crewId = recordedCrew.get();
                recorded.bindings().stream()
                        .filter(binding -> PROVIDER.equals(binding.providerId()) && binding.threadId() != null)
                        .findFirst()
                        .ifPresent(binding -> cacheIfAbsent(crewId,
                                new CrewPlace(binding.chatId(), null, Optional.of(binding.threadId()))));
            }
        } catch (RuntimeException failure) {
            Log.warnf("Discord: crew threads not loaded error=%s", failure.getClass().getSimpleName());
        }
    }

    synchronized Optional<String> threadId(String crewId) {
        return Optional.ofNullable(byCrew.get(crewId)).flatMap(CrewPlace::threadId);
    }

    synchronized Optional<String> cardMessageId(String crewId) {
        return Optional.ofNullable(byCrew.get(crewId)).map(CrewPlace::cardMessageId);
    }

    /** Keeps the place in memory first, then records it; a thread already known is kept when {@code place} has none. */
    void remember(String crewId, CrewPlace place) {
        cache(crewId, place);
        persist(crewId);
    }

    synchronized Optional<String> parentChannelForThread(String threadChannelId) {
        return crewForThread(threadChannelId).map(byCrew::get).map(CrewPlace::parentChannelId);
    }

    /** The crew whose thread is {@code threadChannelId}. */
    synchronized Optional<String> crewForThread(String threadChannelId) {
        return Optional.ofNullable(crewByThread.get(threadChannelId));
    }

    synchronized Optional<CrewPlace> session(String crewId) {
        return Optional.ofNullable(byCrew.get(crewId));
    }

    private synchronized void cache(String crewId, CrewPlace place) {
        CrewPlace previous = byCrew.get(crewId);
        CrewPlace merged = place.threadId().isEmpty() && previous != null
                ? new CrewPlace(place.parentChannelId(), place.cardMessageId(), previous.threadId())
                : place;
        byCrew.put(crewId, merged);
        if (previous != null) {
            previous.threadId().ifPresent(crewByThread::remove);
        }
        merged.threadId().ifPresent(thread -> crewByThread.put(thread, crewId));
    }

    private synchronized void cacheIfAbsent(String crewId, CrewPlace place) {
        if (!byCrew.containsKey(crewId)) {
            cache(crewId, place);
        }
    }

    private void persist(String crewId) {
        Optional<CrewPlace> place = session(crewId);
        if (place.isEmpty() || place.get().threadId().isEmpty()) {
            return;
        }
        SessionBinding binding = new SessionBinding(PROVIDER, place.get().parentChannelId(),
                place.get().threadId().get());
        try {
            String id = CrewSessionId.of(crewId);
            Optional<Session> previous = store.findRecorded(id);
            if (previous.filter(saved -> saved.bindings().equals(List.of(binding))).isPresent()) {
                return;
            }
            Instant now = Instant.now();
            store.save(new Session(id, SessionKind.CREW, SessionStatus.ACTIVE, Lifetime.EPHEMERAL, null, null,
                    null, null, previous.map(Session::createdAt).orElse(now), now, now, null, null,
                    List.of(binding)));
        } catch (RuntimeException failure) {
            Log.warnf("Discord: crew thread not recorded crew=%s error=%s", crewId,
                    failure.getClass().getSimpleName());
        }
    }

    void attachThread(GatewayDiscordClient gateway, String parentChannelId, String messageId, String crewTitle,
            String crewId, String openingLine) {
        String threadName = threadName(crewTitle);
        gateway.getMessageById(Snowflake.of(parentChannelId), Snowflake.of(messageId))
                .flatMap(message -> message.startThread(StartThreadFromMessageSpec.builder()
                        .name(threadName)
                        .autoArchiveDuration(ThreadChannel.AutoArchiveDuration.DURATION1)
                        .build()))
                .doOnNext(thread -> cache(crewId,
                        new CrewPlace(parentChannelId, messageId, Optional.of(thread.getId().asString()))))
                .flatMap(thread -> Mono.fromRunnable(() -> persist(crewId))
                        .subscribeOn(Schedulers.boundedElastic())
                        .then(postToThread(gateway, thread.getId().asString(), openingLine)))
                .subscribe(
                        ignored -> {},
                        error -> Log.warnf("Discord: crew thread opening failed crew=%s error=%s", crewId,
                                error.getClass().getSimpleName()),
                        () -> Log.debugf("Discord: crew thread opened crew=%s", crewId));
    }

    void sendThreadLine(GatewayDiscordClient gateway, String crewId, String line) {
        session(crewId).flatMap(CrewPlace::threadId).ifPresent(threadId ->
                postToThread(gateway, threadId, line).subscribe(
                        ignored -> {},
                        error -> Log.warnf("Discord: crew thread line failed crew=%s error=%s", crewId,
                                error.getClass().getSimpleName())));
    }

    void archive(GatewayDiscordClient gateway, String crewId) {
        session(crewId).flatMap(CrewPlace::threadId).ifPresent(threadId ->
                gateway.getChannelById(Snowflake.of(threadId))
                        .ofType(ThreadChannel.class)
                        .flatMap(thread -> thread.edit(ThreadChannelEditSpec.builder().archived(true).build()))
                        .subscribe(
                                ignored -> Log.debugf("Discord: crew thread archived crew=%s", crewId),
                                error -> Log.warnf("Discord: crew thread archive failed crew=%s error=%s", crewId,
                                        error.getClass().getSimpleName())));
    }

    private static Mono<Void> postToThread(GatewayDiscordClient gateway, String threadId,
            String line) {
        MessageCreateRequest request = DiscordCardMessages.proseRequest(line, DiscordProviderAdapter.newNonce());
        return gateway.getRestClient().getChannelById(Snowflake.of(threadId))
                .createMessage(request)
                .then();
    }

    private static String threadName(String title) {
        String clean = title.strip();
        if (clean.isBlank()) {
            clean = "Crew";
        }
        return clean.length() > 90 ? clean.substring(0, 89) + "…" : clean;
    }
}
