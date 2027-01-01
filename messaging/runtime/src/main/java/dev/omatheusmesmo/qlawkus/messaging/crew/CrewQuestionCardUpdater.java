package dev.omatheusmesmo.qlawkus.messaging.crew;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.crew.CrewQuestionPromptEvent;
import dev.omatheusmesmo.qlawkus.crew.CrewQuestionSettledEvent;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService;
import io.quarkus.logging.Log;

/**
 * Edits a worker question card in place once it is answered, refused, timed out, or cancelled, removing its
 * buttons so stale choices cannot be pressed.
 */
@ApplicationScoped
public class CrewQuestionCardUpdater {

    static final int MAX_CARDS = 256;
    private static final Duration EDIT_WAIT = Duration.ofSeconds(30);

    private record Shown(String providerId, String chatId, String messageRef) {
    }

    private final NotificationService notifications;
    private final Map<String, Shown> shown = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Shown> eldest) {
            return size() > MAX_CARDS;
        }
    };

    @Inject
    public CrewQuestionCardUpdater(NotificationService notifications) {
        this.notifications = notifications;
    }

    /** Remembers that the prompt for {@code event} is shown as {@code messageRef}. */
    public synchronized void shown(CrewQuestionPromptEvent event, String targetChatId, String messageRef) {
        shown.put(event.questionId(), new Shown(event.providerId(), targetChatId, messageRef));
    }

    void onSettled(@ObservesAsync CrewQuestionSettledEvent event) {
        Shown card;
        synchronized (this) {
            card = shown.remove(event.questionId());
        }
        if (card == null && event.hasMessageRef()) {
            card = new Shown(event.providerId(), event.chatId(), event.messageId());
        }
        if (card == null) {
            return;
        }
        try {
            notifications.updateCard(card.providerId(), card.chatId(), card.messageRef(),
                    event.settledCard(), null).await().atMost(EDIT_WAIT);
        } catch (RuntimeException failure) {
            Log.warnf("Crew question %s card update failed provider=%s error=%s", event.questionId(),
                    card.providerId(), failure.getClass().getSimpleName());
        }
    }
}
