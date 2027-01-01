package dev.omatheusmesmo.qlawkus.approval;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardField;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardText;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;

/**
 * The owner prompt for a request that waits for a decision, and the payloads of its decision buttons.
 * The payloads are the callback protocol that {@code ApprovalCallbacks} turns back into the typed command, so
 * they must not change.
 */
public final class ApprovalCards {

    public static final String PAYLOAD_PREFIX = "qa";
    public static final String APPROVE = "approve";
    public static final String DENY = "deny";
    public static final String GRANT = "grant";
    public static final String APPROVE_ALL = "approveall";
    public static final String DENY_ALL = "denyall";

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

    public static MessageCard prompt(ApprovalRequest request, Optional<ApprovalEffect> effect, String context,
            String language) {
        return prompt(request, effect, context, language, Optional.empty());
    }

    /**
     * The same card with the words code owns in {@code language} (Portuguese or English; anything else reads
     * English). The effect's title, summary and button labels are kept as they come, since the summary was already
     * asked for this language, and the two default buttons are translated. A {@code grantFor} lifetime adds the
     * action that approves the call and grants its tool for that long.
     */
    public static MessageCard prompt(ApprovalRequest request, Optional<ApprovalEffect> effect, String context,
            String language, Optional<Duration> grantFor) {
        return prompt(request, effect, context, Optional.empty(), language, grantFor);
    }

    public static MessageCard prompt(ApprovalRequest request, Optional<ApprovalEffect> effect, String context,
            Optional<String> note, String language, Optional<Duration> grantFor) {
        ApprovalMessages messages = ApprovalMessages.of(language);
        String title = effect.map(ApprovalEffect::title).orElseGet(messages::genericTitle);
        MessageCard.Builder card = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, title)
                .line(new UntrustedText(effect.map(ApprovalEffect::summary)
                        .orElseGet(() -> headline(request, messages))));
        if (!context.isBlank()) {
            card.line(new OwnedText(context));
        }
        note.ifPresent(text -> card.line(new UntrustedText(text)));
        card.language(language)
                .line(new OwnedText(messages.expiresIn(messages.lifetime(Duration.between(request.createdAt(),
                        request.expiresAt())))))
                .footer(messages.request() + " " + request.id())
                .action(new CardAction(label(effect.map(ApprovalEffect::approveLabel), ApprovalEffect.APPROVE,
                        messages.approveLabel()), approvePayload(request.id()), "/" + APPROVE + " " + request.id(),
                        CardTone.POSITIVE))
                .action(new CardAction(label(effect.map(ApprovalEffect::denyLabel), ApprovalEffect.DENY,
                        messages.denyLabel()), denyPayload(request.id()), "/" + DENY + " " + request.id(),
                        CardTone.NEGATIVE));
        grantFor.ifPresent(lifetime -> card.action(new CardAction(messages.grantLabel(lifetime),
                grantPayload(request.id()), "/" + APPROVE + " " + request.id() + " " + GRANT, CardTone.NEUTRAL)));
        return card.build();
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

    /**
     * One card for requests held in the same turn: a line per request (the summary its own card carries), one shared
     * context line when every request has the same one, the earliest expiry, and two buttons that decide every
     * request. {@code prompts} are the individual cards of {@code requests}, in the same order. The buttons carry
     * the first request's id, which {@code ApprovalBatches} maps back to the group, and their typed form names every
     * id, so a channel without buttons or a restart loses nothing.
     */
    public static MessageCard batch(List<ApprovalRequest> requests, List<MessageCard> prompts, String language) {
        ApprovalMessages messages = ApprovalMessages.of(language);
        String lead = requests.get(0).id();
        String ids = requests.stream().map(ApprovalRequest::id).collect(Collectors.joining(" "));
        MessageCard.Builder card = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU,
                messages.batchTitle(requests.size()));
        sharedContext(prompts).ifPresent(context -> card.line(new OwnedText(context)));
        Instant earliest = requests.stream().map(ApprovalRequest::expiresAt).min(Instant::compareTo).orElseThrow();
        card.line(new OwnedText(messages.expiresIn(messages.lifetime(Duration.between(requests.get(0).createdAt(),
                earliest)))));
        for (int item = 0; item < prompts.size(); item++) {
            card.field(CardState.NEEDS_YOU, String.valueOf(item + 1), prompts.get(item).lines().get(0));
        }
        return card.language(language).footer(messages.requestCount(requests.size()))
                .action(new CardAction(messages.approveAllLabel(), approveAllPayload(lead), "/" + APPROVE + " " + ids,
                        CardTone.POSITIVE))
                .action(new CardAction(messages.denyAllLabel(), denyAllPayload(lead), "/" + DENY + " " + ids,
                        CardTone.NEGATIVE))
                .build();
    }

    /**
     * The batch card {@code prompt} with each line showing where its request is now. The buttons and the expiry stay
     * while any request still waits; the card as a whole takes the state of the request that needs the owner most.
     * {@code requests} are the current requests, in the order {@link #batch} was given them.
     */
    public static MessageCard settledBatch(MessageCard prompt, List<ApprovalRequest> requests, String language) {
        ApprovalMessages messages = ApprovalMessages.of(language);
        boolean waiting = requests.stream().anyMatch(request -> request.status() == ApprovalStatus.PENDING);
        MessageCard.Builder card = MessageCard.builder(prompt.kind(), batchState(requests), prompt.title())
                .language(language);
        List<CardText> lines = prompt.lines();
        lines.subList(0, waiting ? lines.size() : lines.size() - 1).forEach(card::line);
        for (int item = 0; item < requests.size(); item++) {
            CardField field = prompt.fields().get(item);
            ApprovalStatus status = requests.get(item).status();
            CardText value = status == ApprovalStatus.PENDING ? field.value()
                    : new UntrustedText(field.value().value() + " - " + messages.outcome(status));
            card.field(stateOf(status), field.label(), value);
        }
        prompt.footer().ifPresent(card::footer);
        if (waiting) {
            prompt.actions().forEach(card::action);
        }
        return card.build();
    }

    private static CardState batchState(List<ApprovalRequest> requests) {
        if (requests.stream().anyMatch(request -> request.status() == ApprovalStatus.PENDING)) {
            return CardState.NEEDS_YOU;
        }
        if (requests.stream().anyMatch(request -> request.status() == ApprovalStatus.APPROVED
                || request.status() == ApprovalStatus.EXECUTING)) {
            return CardState.WORKING;
        }
        if (requests.stream().anyMatch(request -> request.status() == ApprovalStatus.NEEDS_REVIEW)) {
            return CardState.NEEDS_YOU;
        }
        if (requests.stream().anyMatch(request -> stateOf(request.status()) == CardState.FAILED)) {
            return CardState.FAILED;
        }
        return CardState.DONE;
    }

    private static Optional<String> sharedContext(List<MessageCard> prompts) {
        List<String> contexts = prompts.stream()
                .map(prompt -> prompt.lines().size() > 2 ? prompt.lines().get(1).value() : "")
                .distinct().toList();
        return contexts.size() == 1 && !contexts.get(0).isBlank() ? Optional.of(contexts.get(0)) : Optional.empty();
    }

    /** The payload of the Approve all button of a batch whose first request is {@code leadId}. */
    public static String approveAllPayload(String leadId) {
        return PAYLOAD_PREFIX + ":" + APPROVE_ALL + ":" + leadId;
    }

    /** The payload of the Deny all button of a batch whose first request is {@code leadId}. */
    public static String denyAllPayload(String leadId) {
        return PAYLOAD_PREFIX + ":" + DENY_ALL + ":" + leadId;
    }

    private static CardState stateOf(ApprovalStatus status) {
        return switch (status) {
            case PENDING, NEEDS_REVIEW -> CardState.NEEDS_YOU;
            case APPROVED, EXECUTING -> CardState.WORKING;
            case EXECUTED, DENIED, CLOSED -> CardState.DONE;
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
    public static String relative(Duration lifetime, String language) {
        return ApprovalMessages.of(language).lifetime(lifetime);
    }

    public static String relative(Duration lifetime) {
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

    /** The payload of the button that approves and grants, short enough for every platform's limit. */
    public static String grantPayload(String requestId) {
        return PAYLOAD_PREFIX + ":" + GRANT + ":" + requestId;
    }

    /** The label of the action that approves a call and grants its tool for {@code grantFor}, in English. */
    public static String grantLabel(Duration grantFor) {
        return ApprovalMessages.of(null).grantLabel(grantFor);
    }
}
