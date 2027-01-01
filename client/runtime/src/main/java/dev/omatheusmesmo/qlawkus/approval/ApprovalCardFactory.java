package dev.omatheusmesmo.qlawkus.approval;

import java.time.Duration;
import java.util.Optional;
import java.util.function.UnaryOperator;

import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.quarkus.logging.Log;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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

    MessageCard prompt(ApprovalRequest request, Optional<UnattendedHolds.Hold> hold, boolean matrixAsks,
            String language, Optional<Duration> grantFor) {
        ApprovalMessages messages = ApprovalMessages.of(language);
        return ApprovalCards.prompt(request, effectOf(request, language).map(this::sanitised),
                context(request, hold, matrixAsks, messages), note(hold, messages), language, grantFor);
    }

    private Optional<ApprovalEffect> effectOf(ApprovalRequest request, String language) {
        if (request.isOwnerAction()) {
            return ownerActionEffect(request, language);
        }
        JsonNode arguments = arguments(request.arguments());
        for (ApprovalSummary summary : summaries) {
            try {
                Optional<ApprovalEffect> effect = summary.describe(request.toolName(), arguments, language);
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

    private Optional<ApprovalEffect> ownerActionEffect(ApprovalRequest request, String language) {
        for (OwnerAction action : ownerActions) {
            if (action.name().equals(request.toolName())) {
                try {
                    return action.describe(request, language);
                } catch (RuntimeException failure) {
                    Log.warnf("Approval description for %s failed (%s)", request.toolName(),
                            failure.getClass().getSimpleName());
                }
            }
        }
        return Optional.empty();
    }

    private ApprovalEffect sanitised(ApprovalEffect effect) {
        return effect.withSummary(bound(clean(effect.summary())));
    }

    private Optional<String> note(Optional<UnattendedHolds.Hold> hold, ApprovalMessages messages) {
        return hold.map(UnattendedHolds.Hold::note)
                .map(this::clean)
                .filter(text -> !text.isEmpty())
                .map(text -> bound(messages.agentReason(text)));
    }

    private String clean(String text) {
        return redactor.apply(text).replaceAll("\\s+", " ").strip();
    }

    private String bound(String text) {
        return text.length() <= maxChars ? text : text.substring(0, maxChars - ELLIPSIS.length()) + ELLIPSIS;
    }

    private static JsonNode arguments(String canonical) {
        try {
            return JSON.readTree(canonical);
        } catch (JacksonException failure) {
            return JSON.createObjectNode();
        }
    }

    private static String context(ApprovalRequest request, Optional<UnattendedHolds.Hold> hold, boolean matrixAsks,
            ApprovalMessages messages) {
        return who(request.memoryId(), messages) + ". " + why(request, hold, matrixAsks, messages);
    }

    private static String who(String memoryId, ApprovalMessages messages) {
        return switch (UnattendedHolds.sourceOf(memoryId)) {
            case AgentMeters.UNATTENDED_SOURCE_HEARTBEAT -> messages.askedByHeartbeat();
            case AgentMeters.UNATTENDED_SOURCE_CREW -> messages.askedByCrew();
            case AgentMeters.UNATTENDED_SOURCE_TRIGGER -> messages.askedByTrigger();
            default -> messages.askedInChat();
        };
    }

    private static String why(ApprovalRequest request, Optional<UnattendedHolds.Hold> hold, boolean matrixAsks,
            ApprovalMessages messages) {
        if (hold.isPresent()) {
            return switch (hold.get().reason()) {
                case AgentMeters.UNATTENDED_REASON_FLOOR -> messages.heldByFloor();
                case AgentMeters.UNATTENDED_REASON_READ_ONLY -> messages.heldReadOnly();
                case AgentMeters.UNATTENDED_REASON_UNCLASSIFIED -> messages.heldUnclassified();
                case UnattendedHolds.REASON_OUTSIDE_CONTENT -> messages.heldAfterReading(hold.get().readWith());
                case UnattendedHolds.REASON_AGENT_DOUBT -> messages.heldBecauseAgentAsked();
                case UnattendedHolds.REASON_SESSION_PAIR -> messages.heldForSessionPair();
                default -> messages.heldUnattended();
            };
        }
        if (request.isOwnerAction()) {
            return messages.ownerActionWaits();
        }
        return matrixAsks ? messages.heldByPermissions() : messages.heldByApprovalSettings();
    }
}
