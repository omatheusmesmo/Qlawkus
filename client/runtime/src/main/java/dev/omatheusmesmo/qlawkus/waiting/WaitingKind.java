package dev.omatheusmesmo.qlawkus.waiting;

import com.fasterxml.jackson.annotation.JsonValue;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** What kind of wait an entry is. The console switches on this for labels. */
@RegisterForReflection
public enum WaitingKind {
    APPROVAL("approval"),
    OWNER_ACTION("owner-action"),
    CREW_QUESTION("crew-question"),
    CREW_STOPPED("crew-stopped"),
    TASK_PAUSED("task-paused"),
    SPENDING_LIMIT("spending-limit"),
    INTERRUPTED("interrupted");

    private final String label;

    WaitingKind(String label) {
        this.label = label;
    }

    @JsonValue
    public String label() {
        return label;
    }
}
