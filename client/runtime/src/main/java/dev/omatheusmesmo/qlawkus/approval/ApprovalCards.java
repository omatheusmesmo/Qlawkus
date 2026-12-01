package dev.omatheusmesmo.qlawkus.approval;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;

/**
 * The owner prompt for a request that waits for a decision, and the payloads of its Approve and Deny buttons.
 * The payloads are the callback protocol that {@code ApprovalCallbacks} turns back into the typed command, so
 * they must not change.
 */
public final class ApprovalCards {

    public static final String PAYLOAD_PREFIX = "qa";
    public static final String APPROVE = "approve";
    public static final String DENY = "deny";

    private ApprovalCards() {
    }

    public static MessageCard prompt(ApprovalRequest request) {
        MessageCard.Builder card = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, "Approval needed");
        if (!request.isOwnerAction()) {
            card.field("Tool", new OwnedText(request.toolName()));
        }
        return card
                .field("Preview", new UntrustedText(request.preview()))
                .field("Expires", new OwnedText(String.valueOf(request.expiresAt())))
                .action(new CardAction("Approve", approvePayload(request.id()), "/" + APPROVE + " " + request.id(),
                        CardTone.POSITIVE))
                .action(new CardAction("Deny", denyPayload(request.id()), "/" + DENY + " " + request.id(),
                        CardTone.NEGATIVE))
                .build();
    }

    /** The payload of the Approve button, short enough for every platform's limit (Telegram allows 64 bytes). */
    public static String approvePayload(String requestId) {
        return PAYLOAD_PREFIX + ":" + APPROVE + ":" + requestId;
    }

    /** The payload of the Deny button. */
    public static String denyPayload(String requestId) {
        return PAYLOAD_PREFIX + ":" + DENY + ":" + requestId;
    }

}
