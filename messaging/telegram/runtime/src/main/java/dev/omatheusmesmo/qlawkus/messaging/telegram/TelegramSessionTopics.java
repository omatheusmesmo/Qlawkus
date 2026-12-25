package dev.omatheusmesmo.qlawkus.messaging.telegram;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import org.eclipse.microprofile.rest.client.inject.RestClient;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.session.NativeThreadSessionSupport;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;

/** Forum topics in a private chat carry task sessions when topic mode is enabled for the bot. */
@ApplicationScoped
public class TelegramSessionTopics implements NativeThreadSessionSupport {

    static final String PROVIDER = "telegram";
    private static final int TOPIC_NAME_MAX = 128;

    private final SessionStore store;
    private final TelegramConfig config;
    private final TelegramBotClient botClient;
    private final ConcurrentHashMap<String, String> titleByTopic = new ConcurrentHashMap<>();

    @Inject
    TelegramSessionTopics(SessionStore store, TelegramConfig config, @RestClient TelegramBotClient botClient) {
        this.store = store;
        this.config = config;
        this.botClient = botClient;
    }

    void onStart(@Observes StartupEvent event) {
        if (config.topicsEnabled()) {
            warm();
        }
    }

    @Override
    public Optional<NewSessionPlace> placeForNew(MessagingMessage message, String title) {
        if (!config.topicsEnabled()) {
            return Optional.empty();
        }
        Optional<String> existing = Optional.ofNullable(message.threadId())
                .filter(thread -> !thread.isBlank());
        if (existing.isPresent()) {
            SessionBinding binding = new SessionBinding(PROVIDER, message.chatId(), existing.get());
            rememberTaskTitle(existing.get(), title);
            return Optional.of(new NewSessionPlace(binding, message.chatId()));
        }
        Optional<String> token = config.botToken();
        if (token.isEmpty()) {
            return Optional.empty();
        }
        String topicName = title.length() > TOPIC_NAME_MAX ? title.substring(0, TOPIC_NAME_MAX) : title;
        try {
            TelegramBotClient.CreateForumTopicResponse response = botClient.createForumTopic(token.get(),
                    new TelegramBotClient.CreateForumTopicRequest(message.chatId(), topicName));
            if (response == null || !response.ok() || response.result() == null) {
                Log.warnf("Telegram: createForumTopic returned no topic chatId=%s", message.chatId());
                return Optional.empty();
            }
            String threadId = String.valueOf(response.result().messageThreadId());
            rememberTaskTitle(threadId, title);
            SessionBinding binding = new SessionBinding(PROVIDER, message.chatId(), threadId);
            return Optional.of(new NewSessionPlace(binding, message.chatId()));
        } catch (RuntimeException failure) {
            Log.warnf("Telegram: createForumTopic failed chatId=%s: %s", message.chatId(),
                    failure.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    @Override
    public Optional<String> boundTaskContext(String threadId) {
        return Optional.ofNullable(titleByTopic.get(threadId))
                .map(title -> "Task session: " + title);
    }

    String contextForTopic(String chatId, String threadId) {
        Optional<String> cached = boundTaskContext(threadId);
        if (cached.isPresent()) {
            return cached.get();
        }
        return store.findByBinding(PROVIDER, chatId, threadId)
                .filter(session -> session.kind() == SessionKind.TASK)
                .map(session -> session.title() == null ? session.id() : session.title())
                .map(title -> {
                    rememberTaskTitle(threadId, title);
                    return "Task session: " + title;
                })
                .orElse("");
    }

    void rememberTaskTitle(String threadId, String title) {
        titleByTopic.put(threadId, title);
    }

    void warm() {
        try {
            for (var session : store.list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED)) {
                if (session.kind() != SessionKind.TASK) {
                    continue;
                }
                session.bindings().stream()
                        .filter(binding -> PROVIDER.equals(binding.providerId()) && binding.threadId() != null)
                        .findFirst()
                        .ifPresent(binding -> rememberTaskTitle(binding.threadId(),
                                session.title() == null ? session.id() : session.title()));
            }
        } catch (RuntimeException failure) {
            Log.warn("Telegram: task topics not loaded", failure);
        }
    }
}
