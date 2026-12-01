package dev.omatheusmesmo.qlawkus.approval;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import io.quarkus.logging.Log;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Builds the card a held request is offered as. It asks the tool's {@link ApprovalSummary} (or the owner
 * action's own description) how the call reads, redacts and bounds that one line, and says who asked and why
 * the call was held. A summary that throws or says nothing gives the generic card: a summary can only make a
 * card clearer, never stop one from being sent.
 */
final class ApprovalCardFactory {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ELLIPSIS = "...";

    private final Iterable<ApprovalSummary> summaries;
    private final Iterable<OwnerAction> ownerActions;
    private final UnaryOperator<String> redactor;
    private final int maxChars;

    ApprovalCardFactory(Iterable<ApprovalSummary> summaries, Iterable<OwnerAction> ownerActions,
            UnaryOperator<String> redactor, int maxChars) {
        this.summaries = summaries;
        this.ownerActions = ownerActions;
        this.redactor = redactor;
        this.maxChars = maxChars;
    }

    MessageCard prompt(ApprovalRequest request, Optional<UnattendedHolds.Hold> hold, boolean matrixAsks) {
        return ApprovalCards.prompt(request, effectOf(request).map(this::sanitised),
                context(request, hold, matrixAsks));
    }

    private Optional<ApprovalEffect> effectOf(ApprovalRequest request) {
        if (request.isOwnerAction()) {
            return ownerActionEffect(request);
        }
        JsonNode arguments = arguments(request.arguments());
        for (ApprovalSummary summary : summaries) {
            try {
                Optional<ApprovalEffect> effect = summary.describe(request.toolName(), arguments);
                if (effect.isPresent()) {
                    return effect;
                }
            } catch (RuntimeException failure) {
                Log.warnf("Approval summary for %s failed (%s)", request.toolName(),
                        failure.getClass().getSimpleName());
            }
        }
        return Optional.empty();
    }

    private Optional<ApprovalEffect> ownerActionEffect(ApprovalRequest request) {
        for (OwnerAction action : ownerActions) {
            if (action.name().equals(request.toolName())) {
                try {
                    return action.describe(request);
                } catch (RuntimeException failure) {
                    Log.warnf("Approval description for %s failed (%s)", request.toolName(),
                            failure.getClass().getSimpleName());
                }
            }
        }
        return Optional.empty();
    }

    private ApprovalEffect sanitised(ApprovalEffect effect) {
        String shown = redactor.apply(effect.summary()).replaceAll("\\s+", " ").strip();
        return effect.withSummary(shown.length() <= maxChars ? shown
                : shown.substring(0, maxChars - ELLIPSIS.length()) + ELLIPSIS);
    }

    private static JsonNode arguments(String canonical) {
        try {
            return JSON.readTree(canonical);
        } catch (JsonProcessingException failure) {
            return JSON.createObjectNode();
        }
    }

    private static String context(ApprovalRequest request, Optional<UnattendedHolds.Hold> hold, boolean matrixAsks) {
        return who(request.memoryId()) + ". " + why(request, hold, matrixAsks);
    }

    private static String who(String memoryId) {
        return switch (UnattendedHolds.sourceOf(memoryId)) {
            case AgentMeters.UNATTENDED_SOURCE_HEARTBEAT -> "Asked by the heartbeat";
            case AgentMeters.UNATTENDED_SOURCE_CREW -> "Asked by a crew worker";
            default -> "Asked in chat";
        };
    }

    private static String why(ApprovalRequest request, Optional<UnattendedHolds.Hold> hold, boolean matrixAsks) {
        if (hold.isPresent()) {
            return switch (hold.get().reason()) {
                case AgentMeters.UNATTENDED_REASON_FLOOR ->
                        "Held because nobody is watching, so deleting and sending wait for you.";
                case AgentMeters.UNATTENDED_REASON_READ_ONLY -> "Held because that conversation may only read.";
                case AgentMeters.UNATTENDED_REASON_UNCLASSIFIED -> "Held because the tool is not classified.";
                default -> "Held because nobody is watching.";
            };
        }
        if (request.isOwnerAction()) {
            return "A change like this always waits for you.";
        }
        return matrixAsks ? "Held by your permission settings." : "Held by your approval settings.";
    }
}
