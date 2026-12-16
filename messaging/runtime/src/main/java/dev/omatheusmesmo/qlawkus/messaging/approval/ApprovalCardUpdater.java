package dev.omatheusmesmo.qlawkus.messaging.approval;

import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.approval.ApprovalChangedEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPromptEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Edits an approval card in place as its request moves on: running, then done, or denied, expired, failed or
 * waiting for review, without its buttons. It remembers the message of each card it delivered, in memory and
 * for the most recent {@link #MAX_CARDS} requests only, so after a restart an old card keeps its buttons and a
 * click on them is answered as already decided. Changes arrive asynchronously and may be out of order, so a
 * card never goes back from a final state to running.
 */
@ApplicationScoped
public class ApprovalCardUpdater {

    static final int MAX_CARDS = 256;
    private static final Duration EDIT_WAIT = Duration.ofSeconds(30);

    private record Shown(String providerId, String chatId, String messageRef, MessageCard prompt, String language) {
    }

    private final NotificationService notifications;
    private final Map<String, Shown> shown = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Shown> eldest) {
            return size() > MAX_CARDS;
        }
    };

    @Inject
    public ApprovalCardUpdater(NotificationService notifications) {
        this.notifications = notifications;
    }

    /** Remembers that the prompt for {@code event} is shown as {@code messageRef}. */
    public synchronized void shown(ApprovalPromptEvent event, String messageRef) {
        shown.put(event.requestId(), new Shown(event.providerId(), event.chatId(), messageRef, event.card(),
                event.language()));
    }

    void onChanged(@ObservesAsync ApprovalChangedEvent event) {
        update(event.request());
    }

    synchronized void update(ApprovalRequest request) {
        Shown card = shown.get(request.id());
        if (card == null) {
            return;
        }
        if (isFinal(request.status())) {
            shown.remove(request.id());
        }
        notifications.updateCard(card.providerId(), card.chatId(), card.messageRef(),
                ApprovalCards.settled(card.prompt(), request, card.language()), request.memoryId()).await().atMost(EDIT_WAIT);
    }

    private static boolean isFinal(ApprovalStatus status) {
        return status != ApprovalStatus.PENDING && status != ApprovalStatus.APPROVED
                && status != ApprovalStatus.EXECUTING;
    }
}
