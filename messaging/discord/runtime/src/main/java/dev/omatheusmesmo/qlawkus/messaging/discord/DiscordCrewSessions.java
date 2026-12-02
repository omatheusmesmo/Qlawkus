package dev.omatheusmesmo.qlawkus.messaging.discord;

import discord4j.common.util.Snowflake;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.entity.channel.ThreadChannel;
import discord4j.core.spec.StartThreadFromMessageSpec;
import discord4j.core.spec.ThreadChannelEditSpec;
import discord4j.discordjson.json.MessageCreateRequest;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Guild crews: the channel holds an accented progress card, and a thread started from that message carries
 * worker updates. Direct messages keep a single card that is edited in place. A session outlives its crew, so a
 * question asked later in an archived thread is still answered there about that crew; only the newest
 * {@value #MAX_SESSIONS} are kept, in memory, so after a restart a thread is answered as a chat of its own.
 */
@ApplicationScoped
public class DiscordCrewSessions {

    record Session(String parentChannelId, String cardMessageId, Optional<String> threadId) {
    }

    static final int MAX_SESSIONS = 64;

    private final Map<String, Session> byCrew = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Session> eldest) {
            return size() > MAX_SESSIONS;
        }
    };

    synchronized Optional<String> threadId(String crewId) {
        return Optional.ofNullable(byCrew.get(crewId)).flatMap(Session::threadId);
    }

    synchronized Optional<String> cardMessageId(String crewId) {
        return Optional.ofNullable(byCrew.get(crewId)).map(Session::cardMessageId);
    }

    synchronized void remember(String crewId, Session session) {
        byCrew.put(crewId, session);
    }

    synchronized Optional<String> parentChannelForThread(String threadChannelId) {
        return crewForThread(threadChannelId).map(byCrew::get).map(Session::parentChannelId);
    }

    /** The crew whose thread is {@code threadChannelId}. */
    synchronized Optional<String> crewForThread(String threadChannelId) {
        return byCrew.entrySet().stream()
                .filter(entry -> entry.getValue().threadId().filter(threadChannelId::equals).isPresent())
                .map(Map.Entry::getKey)
                .findFirst();
    }

    synchronized Optional<Session> session(String crewId) {
        return Optional.ofNullable(byCrew.get(crewId));
    }

    void attachThread(GatewayDiscordClient gateway, String parentChannelId, String messageId, String crewTitle,
            String crewId, String openingLine) {
        String threadName = threadName(crewTitle);
        gateway.getMessageById(Snowflake.of(parentChannelId), Snowflake.of(messageId))
                .flatMap(message -> message.startThread(StartThreadFromMessageSpec.builder()
                        .name(threadName)
                        .autoArchiveDuration(ThreadChannel.AutoArchiveDuration.DURATION1)
                        .build()))
                .flatMap(thread -> postToThread(gateway, thread.getId().asString(), openingLine)
                        .thenReturn(thread))
                .doOnNext(thread -> remember(crewId,
                        new Session(parentChannelId, messageId, Optional.of(thread.getId().asString()))))
                .subscribe(
                        ignored -> Log.debugf("Discord: crew thread opened crew=%s", crewId),
                        error -> Log.warnf("Discord: crew thread was not opened crew=%s error=%s", crewId,
                                error.getClass().getSimpleName()));
    }

    void sendThreadLine(GatewayDiscordClient gateway, String crewId, String line) {
        session(crewId).flatMap(Session::threadId).ifPresent(threadId ->
                postToThread(gateway, threadId, line).subscribe(
                        ignored -> {},
                        error -> Log.warnf("Discord: crew thread line failed crew=%s error=%s", crewId,
                                error.getClass().getSimpleName())));
    }

    void archive(GatewayDiscordClient gateway, String crewId) {
        session(crewId).flatMap(Session::threadId).ifPresent(threadId ->
                gateway.getChannelById(Snowflake.of(threadId))
                        .ofType(ThreadChannel.class)
                        .flatMap(thread -> thread.edit(ThreadChannelEditSpec.builder().archived(true).build()))
                        .subscribe(
                                ignored -> Log.debugf("Discord: crew thread archived crew=%s", crewId),
                                error -> Log.warnf("Discord: crew thread archive failed crew=%s error=%s", crewId,
                                        error.getClass().getSimpleName())));
    }

    private static reactor.core.publisher.Mono<Void> postToThread(GatewayDiscordClient gateway, String threadId,
            String line) {
        MessageCreateRequest request = DiscordCardMessages.proseRequest(line, UUID.randomUUID().toString());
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
