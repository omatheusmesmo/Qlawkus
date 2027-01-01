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
    static final String REASON_AGENT_DOUBT = "agent_doubt";
    static final String REASON_SESSION_PAIR = "session_pair";

    private static final ThreadLocal<Hold> CURRENT = new ThreadLocal<>();

    /**
     * The conversation kind that made the call and the reason it was held.
     *
     * @param readWith the tool that read the outside content the call was held for, or {@code null}
     * @param note the model's untrusted reason when it flagged the call with {@code askFirst}, or {@code null}
     */
    public record Hold(String source, String reason, String readWith, String note) {

        public Hold(String source, String reason) {
            this(source, reason, null, null);
        }

        public Hold(String source, String reason, String readWith) {
            this(source, reason, readWith, null);
        }

        Hold withNote(String note) {
            return new Hold(source, reason, readWith, note);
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

    /** Keeps the model's reason on the current hold, or opens one when nothing else held the call. */
    public static void recordDoubt(String note) {
        Hold existing = CURRENT.get();
        CURRENT.set(existing != null ? existing.withNote(note) : new Hold(null, REASON_AGENT_DOUBT, null, note));
    }

    /** Records that the call waits for a session pair grant, unless another hold already explained why. */
    public static void recordSessionPair() {
        if (CURRENT.get() == null) {
            CURRENT.set(new Hold(null, REASON_SESSION_PAIR));
        }
    }

    /** Whether a hold reason was already recorded for the current call on this thread. */
    public static boolean hasCurrent() {
        return CURRENT.get() != null;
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
