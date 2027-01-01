package dev.omatheusmesmo.qlawkus.autonomy;

import java.util.Locale;

/** What starts a turn with nobody asking for it at that moment. */
public enum AutonomySource {
    SCHEDULED_TASK,
    ROUTINE,
    HEARTBEAT,
    CREW,
    SESSION_MESSAGE,
    TRIGGER;

    /** The name used in the REST answer, the meter tag and the log. */
    public String label() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
