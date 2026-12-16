package dev.omatheusmesmo.qlawkus.approval;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import java.time.Duration;
import java.util.Optional;

/**
 * The owner prompt for a request that waits for a decision, and the payloads of its two decision buttons.
 * The payloads are the callback protocol that {@code ApprovalCallbacks} turns back into the typed command, so
 * they must not change.
 */
public final class ApprovalCards {

    public static final String PAYLOAD_PREFIX = "qa";
    public static final String APPROVE = "approve";
    public static final String DENY = "deny";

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
        return prompt(request, effect, context, null);
    }

    /**
     * The same card with the words code owns in {@code language} (Portuguese or English; anything else reads
     * English). A tool's own title, summary and button labels are kept as it wrote them, and the two default
     * buttons are translated.
     */
    public static MessageCard prompt(ApprovalRequest request, Optional<ApprovalEffect> effect, String context,
            String language) {
        ApprovalMessages messages = ApprovalMessages.of(language);
        String title = effect.map(ApprovalEffect::title).orElseGet(messages::genericTitle);
        MessageCard.Builder card = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, title)
                .line(new UntrustedText(effect.map(ApprovalEffect::summary)
                        .orElseGet(() -> headline(request, messages))));
        if (!context.isBlank()) {
            card.line(new OwnedText(context));
        }
        return card
                .line(new OwnedText(messages.expiresIn(messages.lifetime(Duration.between(request.createdAt(),
                        request.expiresAt())))))
                .footer(messages.request() + " " + request.id())
                .action(new CardAction(label(effect.map(ApprovalEffect::approveLabel), ApprovalEffect.APPROVE,
                        messages.approveLabel()), approvePayload(request.id()), "/" + APPROVE + " " + request.id(),
                        CardTone.POSITIVE))
                .action(new CardAction(label(effect.map(ApprovalEffect::denyLabel), ApprovalEffect.DENY,
                        messages.denyLabel()), denyPayload(request.id()), "/" + DENY + " " + request.id(),
                        CardTone.NEGATIVE))
                .build();
    }

    /**
     * The card that asked for {@code request}, showing the state it reached: the same title and summary, the
     * expiry line replaced by what happened, and no buttons. {@code prompt} must come from {@link #prompt}, whose
     * last line is the expiry. Only code-owned text is added, never the tool's result.
     */
    public static MessageCard settled(MessageCard prompt, ApprovalRequest request) {
        return settled(prompt, request, null);
    }

    /** {@link #settled(MessageCard, ApprovalRequest)} with the outcome sentence in {@code language}. */
    public static MessageCard settled(MessageCard prompt, ApprovalRequest request, String language) {
        MessageCard.Builder card = MessageCard.builder(prompt.kind(), stateOf(request.status()), prompt.title());
        prompt.lines().subList(0, prompt.lines().size() - 1).forEach(card::line);
        card.line(new OwnedText(ApprovalMessages.of(language).outcome(request.status())));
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

    private static String headline(ApprovalRequest request, ApprovalMessages messages) {
        return request.isOwnerAction() ? request.preview() : messages.run(request.toolName());
    }

    private static String label(Optional<String> toolLabel, String defaultLabel, String translated) {
        return toolLabel.filter(label -> !label.equals(defaultLabel)).orElse(translated);
    }

    /** A lifetime as an owner reads it: "24 h", "90 min", "3 days" (or "3 dias"). */
    static String relative(Duration lifetime, String language) {
        return ApprovalMessages.of(language).lifetime(lifetime);
    }

    static String relative(Duration lifetime) {
        return relative(lifetime, null);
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
