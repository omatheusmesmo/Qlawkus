package dev.omatheusmesmo.qlawkus.approval;

import java.time.Duration;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;

/**
 * The owner prompt for a request that waits for a decision, and the payloads of its two decision buttons.
 * The payloads are the callback protocol that {@code ApprovalCallbacks} turns back into the typed command, so
 * they must not change.
 */
public final class ApprovalCards {

    public static final String PAYLOAD_PREFIX = "qa";
    public static final String APPROVE = "approve";
    public static final String DENY = "deny";
    private static final String GENERIC_TITLE = "Approval needed";

    private ApprovalCards() {
    }

    /** The generic card, for a caller with no summary and no context to offer. */
    public static MessageCard prompt(ApprovalRequest request) {
        return prompt(request, Optional.empty(), "");
    }

    /**
     * The card for a held request: the effect's title and summary, or the generic "Run &lt;tool&gt;" when none
     * is known, then the context line, the relative expiry, and the request id once in the footer. The summary
     * must already be redacted and bounded. The raw arguments are never on the card; they stay on the request.
     */
    public static MessageCard prompt(ApprovalRequest request, Optional<ApprovalEffect> effect, String context) {
        String title = effect.map(ApprovalEffect::title).orElse(GENERIC_TITLE);
        MessageCard.Builder card = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, title)
                .line(new UntrustedText(effect.map(ApprovalEffect::summary).orElseGet(() -> headline(request))));
        if (!context.isBlank()) {
            card.line(new OwnedText(context));
        }
        return card
                .line(new OwnedText("Expires in " + relative(Duration.between(request.createdAt(),
                        request.expiresAt()))))
                .footer("Request " + request.id())
                .action(new CardAction(effect.map(ApprovalEffect::approveLabel).orElse(ApprovalEffect.APPROVE),
                        approvePayload(request.id()), "/" + APPROVE + " " + request.id(), CardTone.POSITIVE))
                .action(new CardAction(effect.map(ApprovalEffect::denyLabel).orElse(ApprovalEffect.DENY),
                        denyPayload(request.id()), "/" + DENY + " " + request.id(), CardTone.NEGATIVE))
                .build();
    }

    /**
     * The card that asked for {@code request}, showing the state it reached: the same title and summary, the
     * expiry line replaced by what happened, and no buttons. {@code prompt} must come from {@link #prompt}, whose
     * last line is the expiry. Only code-owned text is added, never the tool's result.
     */
    public static MessageCard settled(MessageCard prompt, ApprovalRequest request) {
        MessageCard.Builder card = MessageCard.builder(prompt.kind(), stateOf(request.status()), prompt.title());
        prompt.lines().subList(0, prompt.lines().size() - 1).forEach(card::line);
        card.line(new OwnedText(outcomeOf(request.status())));
        prompt.footer().ifPresent(card::footer);
        return card.build();
    }

    private static CardState stateOf(ApprovalStatus status) {
        return switch (status) {
            case PENDING, NEEDS_REVIEW -> CardState.NEEDS_YOU;
            case APPROVED, EXECUTING -> CardState.WORKING;
            case EXECUTED, DENIED -> CardState.DONE;
            case FAILED, EXPIRED -> CardState.FAILED;
        };
    }

    private static String outcomeOf(ApprovalStatus status) {
        return switch (status) {
            case PENDING -> "Waiting for a decision.";
            case APPROVED, EXECUTING -> "Approved, running now.";
            case EXECUTED -> "Approved and done.";
            case DENIED -> "Denied, so nothing ran.";
            case FAILED -> "Did not complete.";
            case EXPIRED -> "Expired without a decision, so nothing ran.";
            case NEEDS_REVIEW -> "Interrupted by a restart; check whether it ran.";
        };
    }

    private static String headline(ApprovalRequest request) {
        return request.isOwnerAction() ? request.preview() : "Run " + request.toolName();
    }

    /** A lifetime as an owner reads it: "24 h", "90 min", "3 days". */
    static String relative(Duration lifetime) {
        long minutes = Math.max(0, Math.round(lifetime.toSeconds() / 60.0));
        if (lifetime.toSeconds() < 60) {
            return "less than a minute";
        }
        if (minutes < 120) {
            return minutes + " min";
        }
        long hours = Math.round(minutes / 60.0);
        if (hours < 48) {
            return hours + " h";
        }
        return Math.round(hours / 24.0) + " days";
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
