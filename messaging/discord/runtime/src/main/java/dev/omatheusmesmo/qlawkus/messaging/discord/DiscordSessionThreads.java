package dev.omatheusmesmo.qlawkus.messaging.discord;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.session.NativeThreadSessionSupport;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import discord4j.common.util.Snowflake;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.entity.Message;
import discord4j.core.object.entity.channel.MessageChannel;
import discord4j.core.object.entity.channel.TextChannel;
import discord4j.core.object.entity.channel.ThreadChannel;
import discord4j.core.spec.StartThreadFromMessageSpec;
import discord4j.discordjson.json.MessageCreateRequest;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import reactor.core.publisher.Mono;

/**
 * Task sessions on Discord: a public thread per task, bound through {@link SessionStore}, with a
 * parent channel the allowlist and tool-progress settings key on.
 */
@ApplicationScoped
public class DiscordSessionThreads implements NativeThreadSessionSupport {

    static final String PROVIDER = "discord";

    private final SessionStore store;
    private final DiscordCrewSessions crewSessions;
    private final ConcurrentHashMap<String, String> parentByThread = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> titleByThread = new ConcurrentHashMap<>();
    private final Set<String> unboundThreads = ConcurrentHashMap.newKeySet();
    private volatile GatewayDiscordClient gateway;

    @Inject
    DiscordSessionThreads(SessionStore store, DiscordCrewSessions crewSessions) {
        this.store = store;
        this.crewSessions = crewSessions;
    }

    void setGateway(GatewayDiscordClient gateway) {
        this.gateway = gateway;
    }

    void onStart(@Observes StartupEvent event) {
        warm();
    }

    void warm() {
        try {
            for (Session session : store.list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED)) {
                if (session.kind() != SessionKind.TASK) {
                    continue;
                }
                session.bindings().stream()
                        .filter(binding -> PROVIDER.equals(binding.providerId()) && binding.threadId() != null)
                        .findFirst()
                        .ifPresent(binding -> cache(binding.threadId(), binding.chatId(),
                                session.title() == null ? session.id() : session.title()));
            }
        } catch (RuntimeException failure) {
            Log.warn("Discord: task threads not loaded", failure);
        }
    }

    void cache(String threadId, String parentChatId, String title) {
        parentByThread.put(threadId, parentChatId);
        titleByThread.put(threadId, title);
        unboundThreads.remove(threadId);
    }

    void forgetThread(String threadId) {
        parentByThread.remove(threadId);
        titleByThread.remove(threadId);
        unboundThreads.remove(threadId);
    }

    Optional<String> parentChatForThread(String threadId) {
        return Optional.ofNullable(parentByThread.get(threadId));
    }

    @Override
    public Optional<NewSessionPlace> placeForNew(MessagingMessage message, String title) {
        GatewayDiscordClient client = gateway;
        if (client == null) {
            return Optional.empty();
        }
        DiscordChannelPlace.Resolved place = DiscordChannelPlace.resolve(client, message.chatId());
        String parent = place.parentChatId();
        if (place.threadId().isPresent() && !crewSessions.crewForThread(place.threadId().get()).isPresent()) {
            String thread = place.threadId().get();
            return Optional.of(new NewSessionPlace(new SessionBinding(PROVIDER, parent, thread), thread));
        }
        if (place.threadId().isPresent()) {
            return Optional.empty();
        }
        return openThread(client, parent, title);
    }

    @Override
    public Optional<String> boundTaskContext(String threadId) {
        return Optional.ofNullable(titleByThread.get(threadId))
                .map(title -> "This message was written in the Discord thread of task \"" + title + "\".");
    }

    void unbindDeletedThread(String parentChatId, String threadId) {
        forgetThread(threadId);
        try {
            store.findByBinding(PROVIDER, parentChatId, threadId)
                    .ifPresent(session -> store.save(
                            session.withoutBinding(PROVIDER, parentChatId, threadId, java.time.Instant.now())));
        } catch (RuntimeException failure) {
            Log.warnf("Discord: task thread binding not cleared thread=%s error=%s", threadId,
                    failure.getClass().getSimpleName());
        }
    }

    MessagingMessage mapThreadMessage(GatewayDiscordClient client, MessagingMessage mapped, String rawChannelId) {
        Optional<String> crew = crewSessions.crewForThread(rawChannelId);
        if (crew.isPresent()) {
            return mapped;
        }
        DiscordChannelPlace.Resolved place = DiscordChannelPlace.resolve(client, rawChannelId);
        String parent = place.parentChatId();
        Optional<String> thread = place.threadId();
        if (thread.isEmpty()) {
            return mapped;
        }
        String threadId = thread.get();
        cacheLookup(parent, threadId);
        String context = boundTaskContext(threadId).orElse("");
        MessagingMessage threaded = mapped.inThread(threadId, context);
        return new MessagingMessage(threaded.providerId(), parent, threaded.userId(), threaded.text(), threaded.audio(),
                threaded.attachments(), threadId, context, threaded.replyToMessageId(), threaded.crewId(), null);
    }

    private void cacheLookup(String parent, String threadId) {
        if (parentByThread.containsKey(threadId)) {
            return;
        }
        if (!unboundThreads.add(threadId)) {
            return;
        }
        store.findByBinding(PROVIDER, parent, threadId)
                .filter(session -> session.kind() == SessionKind.TASK)
                .ifPresent(session -> cache(threadId, parent,
                        session.title() == null ? session.id() : session.title()));
    }

    private Optional<NewSessionPlace> openThread(GatewayDiscordClient client, String parentChannelId, String title) {
        try {
            String threadName = threadName(title);
            Message starter = client.getChannelById(Snowflake.of(parentChannelId))
                    .ofType(TextChannel.class)
                    .flatMap(channel -> channel.createMessage("Starting task thread…"))
                    .block();
            if (starter == null) {
                Log.warnf("Discord: task thread not opened channel=%s reason=not_a_text_channel", parentChannelId);
                return Optional.empty();
            }
            ThreadChannel thread = startThreadFromStarter(starter, threadName).block();
            if (thread == null) {
                return Optional.empty();
            }
            String threadId = thread.getId().asString();
            return finishOpenedThread(client, parentChannelId, threadId, title);
        } catch (RuntimeException failure) {
            Log.warnf("Discord: task thread not opened channel=%s error=%s", parentChannelId,
                    failure.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    static String threadName(String title) {
        String clean = title.strip();
        if (clean.isBlank()) {
            clean = "Task";
        }
        return clean.length() > 90 ? clean.substring(0, 89) + "…" : clean;
    }

    static String sessionOpeningLine(String title) {
        return "**" + title + "**\nTask session. Messages here stay in this task's transcript.";
    }

    Mono<ThreadChannel> startThreadFromStarter(Message starter, String threadName) {
        return starter.startThread(StartThreadFromMessageSpec.builder()
                .name(threadName)
                .autoArchiveDuration(ThreadChannel.AutoArchiveDuration.DURATION4)
                .build());
    }

    Optional<NewSessionPlace> finishOpenedThread(
            GatewayDiscordClient client, String parentChannelId, String threadId, String title) {
        cache(threadId, parentChannelId, title);
        postToThread(client, threadId, sessionOpeningLine(title)).block();
        return Optional.of(new NewSessionPlace(new SessionBinding(PROVIDER, parentChannelId, threadId), threadId));
    }

    private static Mono<Void> postToThread(GatewayDiscordClient gateway, String threadId, String line) {
        MessageCreateRequest request = DiscordCardMessages.proseRequest(line, DiscordProviderAdapter.newNonce());
        return gateway.getRestClient().getChannelById(Snowflake.of(threadId))
                .createMessage(request)
                .then();
    }
}
