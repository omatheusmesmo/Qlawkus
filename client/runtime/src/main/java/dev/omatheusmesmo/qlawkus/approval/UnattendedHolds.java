package dev.omatheusmesmo.qlawkus.approval;

import java.util.Optional;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;

/**
 * Carries the reason a call was held from the requirement or the guard that decided it to the approval
 * service that records the request. The requirement counts the hold; the service logs it next to the request
 * id and whether that request was reused, which only the service knows.
 *
 * <p>
 * The hand-over is a thread-local because the two run back to back on the calling thread: the policy
 * asks the requirements, then the gate records the request. {@link ApprovalPolicy#requires} clears any hold
 * left by an earlier decision, so a call that is not held never inherits one.
 */
public final class UnattendedHolds {

    static final String REASON_OUTSIDE_CONTENT = "outside_content";

    private static final ThreadLocal<Hold> CURRENT = new ThreadLocal<>();

    /**
     * The conversation kind that made the call and the reason it was held.
     *
     * @param readWith the tool that read the outside content the call was held for, or {@code null}
     */
    public record Hold(String source, String reason, String readWith) {

        public Hold(String source, String reason) {
            this(source, reason, null);
        }
    }

    private UnattendedHolds() {
    }

    /** Counts one hold of an unattended call and keeps it for the gate that records the request. */
    public static void record(AgentMeters meters, String memoryId, String reason) {
        String source = sourceOf(memoryId);
        meters.unattendedHold(source, reason);
        CURRENT.set(new Hold(source, reason));
    }

    /** Counts one call held because its turn read outside content, and keeps it like {@link #record}. */
    public static void recordExposure(AgentMeters meters, String toolName, Optional<String> readWith) {
        meters.exposureAsk(toolName);
        CURRENT.set(new Hold(null, REASON_OUTSIDE_CONTENT, readWith.orElse(null)));
    }

    static Optional<Hold> take() {
        Hold hold = CURRENT.get();
        CURRENT.remove();
        return Optional.ofNullable(hold);
    }

    static void clear() {
        CURRENT.remove();
    }

    static String sourceOf(String memoryId) {
        if (ConversationId.HEARTBEAT.equals(memoryId)) {
            return AgentMeters.UNATTENDED_SOURCE_HEARTBEAT;
        }
        if (ConversationId.isCrew(memoryId)) {
            return AgentMeters.UNATTENDED_SOURCE_CREW;
        }
        if (ConversationId.isTrigger(memoryId)) {
            return AgentMeters.UNATTENDED_SOURCE_TRIGGER;
        }
        return AgentMeters.UNATTENDED_SOURCE_OTHER;
    }
}
