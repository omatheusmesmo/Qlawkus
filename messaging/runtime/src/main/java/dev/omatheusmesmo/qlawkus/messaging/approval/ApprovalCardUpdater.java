package dev.omatheusmesmo.qlawkus.messaging.approval;

import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.approval.ApprovalBatchPromptEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.approval.ApprovalChangedEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPromptEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService;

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

    private static final class BatchShown {

        private final String providerId;
        private final String chatId;
        private final String messageRef;
        private final MessageCard prompt;
        private final String language;
        private final List<String> ids;
        private final Map<String, ApprovalRequest> latest = new HashMap<>();
        private MessageCard last;

        BatchShown(ApprovalBatchPromptEvent event, String messageRef) {
            this.providerId = event.providerId();
            this.chatId = event.chatId();
            this.messageRef = messageRef;
            this.prompt = event.card();
            this.language = event.language();
            this.ids = event.requests().stream().map(ApprovalRequest::id).toList();
            event.requests().forEach(request -> latest.put(request.id(), request));
        }
    }

    private final NotificationService notifications;
    private final Map<String, BatchShown> batchShown = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, BatchShown> eldest) {
            return size() > MAX_CARDS;
        }
    };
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

    /**
     * Remembers that the batch card for {@code event} is shown as {@code messageRef}, under every request it covers.
     * Each change of one of them re-draws the whole card from the latest state of all of them.
     */
    public synchronized void shownBatch(ApprovalBatchPromptEvent event, String messageRef) {
        BatchShown card = new BatchShown(event, messageRef);
        card.ids.forEach(id -> batchShown.put(id, card));
    }

    void onChanged(@ObservesAsync ApprovalChangedEvent event) {
        update(event.request());
    }

    synchronized void update(ApprovalRequest request) {
        BatchShown batch = batchShown.get(request.id());
        if (batch != null) {
            updateBatch(batch, request);
            return;
        }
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

    private void updateBatch(BatchShown batch, ApprovalRequest request) {
        ApprovalRequest known = batch.latest.get(request.id());
        if (known != null && isFinal(known.status()) && !isFinal(request.status())) {
            return;
        }
        batch.latest.put(request.id(), request);
        List<ApprovalRequest> current = batch.ids.stream().map(batch.latest::get).toList();
        if (current.stream().allMatch(item -> isFinal(item.status()))) {
            batch.ids.forEach(batchShown::remove);
        }
        MessageCard card = ApprovalCards.settledBatch(batch.prompt, current, batch.language);
        if (card.equals(batch.last)) {
            return;
        }
        batch.last = card;
        notifications.updateCard(batch.providerId, batch.chatId, batch.messageRef, card, request.memoryId()).await()
                .atMost(EDIT_WAIT);
    }

    private static boolean isFinal(ApprovalStatus status) {
        return status != ApprovalStatus.PENDING && status != ApprovalStatus.APPROVED
                && status != ApprovalStatus.EXECUTING;
    }
}
