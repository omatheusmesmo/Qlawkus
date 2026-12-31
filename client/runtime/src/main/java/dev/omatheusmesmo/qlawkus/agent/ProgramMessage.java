package dev.omatheusmesmo.qlawkus.agent;

import java.util.Arrays;
import java.util.Optional;

/**
 * The messages that start a turn in the owner's conversation without the owner writing them. Each one opens with a
 * fixed text, so a reader of the conversation can tell them from the owner's own words: their language is not the
 * owner's, and they hold no fact about the owner.
 */
public enum ProgramMessage {

    SCHEDULED_TASK("A task the owner asked you to schedule is due now (", true),
    ROUTINE(" routine is due now (it is ", true),
    APPROVAL_DECISION("Owner decision on approval request ", false),
    AUTHORIZATION("Google authorization is now complete. ", false),
    SESSION_MESSAGE("Another session of the owner wrote to this one. ", true);

    private final String opening;
    private final boolean recurring;

    ProgramMessage(String opening, boolean recurring) {
        this.opening = opening;
        this.recurring = recurring;
    }

    public String opening() {
        return opening;
    }

    /** Whether the turn is work of its own, and not the rest of something the owner just asked for. */
    public boolean recurring() {
        return recurring;
    }

    public static Optional<ProgramMessage> of(String message) {
        return message == null ? Optional.empty()
                : Arrays.stream(values()).filter(kind -> message.contains(kind.opening)).findFirst();
    }
}
