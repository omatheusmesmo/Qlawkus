package dev.omatheusmesmo.qlawkus.agent;

import java.util.Locale;

/**
 * Why the agent sends a message that is not the reply of a turn in the chat. It decides two things: whether the message
 * waits for the quiet hours to end, and whether it counts for the limit of messages per chat. A new sender picks the
 * origin that fits, and when none does, the two answers are the decision to take.
 */
public enum MessageOrigin {

    /** The result of a scheduled task, and the notices that it failed. */
    SCHEDULED_TASK(true, true),
    ROUTINE(true, true),
    HEARTBEAT(true, true),
    TRIGGER(true, true),
    /** A crew that a schedule started. */
    SCHEDULED_CREW(true, true),
    /** Something about the agent itself that can wait for the morning. */
    SYSTEM_NOTICE(true, true),
    /** A crew the owner asked for and may be waiting for. */
    CREW(false, true),
    BACKGROUND_JOB(false, true),
    SESSION_MESSAGE(false, true),
    /** An access the owner has to give again, usually in the middle of a turn. */
    AUTH_NOTICE(false, true),
    /** The answer to something the owner just did, such as an approval. */
    REPLY(false, false),
    /** An alarm that must reach the owner at any hour and whatever else was sent. */
    SECURITY(false, false);

    private final boolean waits;
    private final boolean counted;

    MessageOrigin(boolean waits, boolean counted) {
        this.waits = waits;
        this.counted = counted;
    }

    /** Whether the message is held during the quiet hours. */
    public boolean waits() {
        return waits;
    }

    /** Whether the message takes a place in the limit of its chat. */
    public boolean counted() {
        return counted;
    }

    /** The name in logs, meters and the console. */
    public String label() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
