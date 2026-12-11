package dev.omatheusmesmo.qlawkus.messaging.slack;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.session.NativeThreadSessionSupport;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.eclipse.microprofile.rest.client.inject.RestClient;

@ApplicationScoped
public class SlackSessionThreads implements NativeThreadSessionSupport {

    static final String PROVIDER = "slack";

    private final SessionStore store;
    private final SlackApiClient apiClient;
    private final SlackConfig config;
    private final ConcurrentHashMap<String, String> titleByThread = new ConcurrentHashMap<>();
    private final Set<String> unboundThreads = ConcurrentHashMap.newKeySet();

    @Inject
    SlackSessionThreads(SessionStore store, @RestClient SlackApiClient apiClient, SlackConfig config) {
        this.store = store;
        this.apiClient = apiClient;
        this.config = config;
    }

    @Override
    public Optional<NewSessionPlace> placeForNew(MessagingMessage message, String title) {
        String channel = message.chatId();
        Optional<String> existingThread = Optional.ofNullable(message.threadId());
        if (existingThread.isPresent()) {
            return Optional.of(new NewSessionPlace(
                    new SessionBinding(PROVIDER, channel, existingThread.get()), channel));
        }
        String token = config.botToken();
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            var response = apiClient.postCard(
                    "Bearer " + token,
                    new SlackApiClient.CardMessageRequest(channel,
                            SlackSessionThreads.sessionOpeningLine(title), java.util.List.of(), false, false));
            if (response == null || !response.ok() || response.ts() == null) {
                Log.warnf("Slack: task thread not opened channel=%s ok=%s error=%s", channel,
                        response != null && response.ok(),
                        response != null ? response.error() : "null_response");
                return Optional.empty();
            }
            rememberTaskTitle(response.ts(), title);
            return Optional.of(
                    new NewSessionPlace(new SessionBinding(PROVIDER, channel, response.ts()), channel));
        } catch (RuntimeException failure) {
            Log.warnf(failure, "Slack: task thread not opened channel=%s", channel);
            return Optional.empty();
        }
    }

    @Override
    public Optional<String> boundTaskContext(String threadId) {
        return Optional.ofNullable(titleByThread.get(threadId))
                .map(taskTitle -> "This message was written in the Slack thread of task \"" + taskTitle + "\".");
    }

    static String sessionOpeningLine(String title) {
        return "*" + title + "*\nTask session. Messages here stay in this task's transcript.";
    }

    MessagingMessage mapEvent(SlackEvent.InnerEvent event) {
        String channel = event.channel();
        String text = event.text() != null ? event.text() : "";
        MessagingMessage mapped = new MessagingMessage(PROVIDER, channel, event.user(), text, Optional.empty());
        String threadTs = event.threadTs();
        if (threadTs == null || threadTs.isBlank()) {
            return mapped;
        }
        Optional<String> cached = boundTaskContext(threadTs);
        if (cached.isPresent()) {
            return mapped.inSlackThread(threadTs, cached.get());
        }
        if (!unboundThreads.add(threadTs)) {
            return mapped.inSlackThread(threadTs, "");
        }
        String context = store.findByBinding(PROVIDER, channel, threadTs)
                .filter(session -> session.kind() == SessionKind.TASK)
                .map(session -> session.title() == null ? session.id() : session.title())
                .map(taskTitle -> {
                    rememberTaskTitle(threadTs, taskTitle);
                    return "This message was written in the Slack thread of task \"" + taskTitle + "\".";
                })
                .orElse("");
        return mapped.inSlackThread(threadTs, context);
    }

    private void rememberTaskTitle(String threadTs, String title) {
        titleByThread.put(threadTs, title);
        unboundThreads.remove(threadTs);
    }
}
