package dev.omatheusmesmo.qlawkus.approval;

import java.util.List;

import dev.omatheusmesmo.qlawkus.card.MessageCard;

/**
 * Tells the owner about a request and hands a decided request back to the agent. The approval service
 * depends on this rather than on CDI events so its state machine can run without a container.
 */
public interface ApprovalNotifier {

    /** Sends {@code text} to the chat the request came from. Does nothing when there is no such chat. */
    void notifyOrigin(ApprovalRequest request, String text);

    /** Offers a request that waits for the owner, as its approval card, to the chat it came from. */
    void prompt(ApprovalRequest request, MessageCard card);

    /**
     * Offers the request as {@link #prompt(ApprovalRequest, MessageCard)} does and says in which language the card
     * was written ({@code null} when the conversation has none settled), so its later states are written in the
     * same one. A notifier that does not care about the language keeps its two-argument form.
     */
    default void prompt(ApprovalRequest request, MessageCard card, String language) {
        prompt(request, card);
    }

    /**
     * Offers requests held in the same turn as one card. {@code cards} are the individual cards of {@code requests},
     * in the same order, and {@code batchCard} is the single card that decides all of them. The default offers each
     * request its own card, for a notifier that has no batch form.
     */
    default void promptBatch(List<ApprovalRequest> requests, List<MessageCard> cards, MessageCard batchCard,
            String language) {
        for (int item = 0; item < requests.size(); item++) {
            prompt(requests.get(item), cards.get(item), language);
        }
    }

    /** Reports an owner decision whose outcome the agent should be told about so it can continue. */
    void decided(ApprovalRequest request);

    /** Reports the newly denied requests of one owner command, excluding previously decided requests. */
    default void deniedBatch(List<ApprovalRequest> requests) {
        requests.forEach(this::decided);
    }

    /**
     * Reports a state the request reached after its prompt (running, done, denied, expired, failed or waiting
     * for review), so the card that asked for it can show the outcome. Called once per state change, after the
     * store recorded it. Does nothing by default.
     */
    default void changed(ApprovalRequest request) {
    }
}
