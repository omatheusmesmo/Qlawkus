package dev.omatheusmesmo.qlawkus.ops;

import io.quarkus.runtime.annotations.RegisterForReflection;
import java.util.Objects;

/**
 * One line of the startup report: a subsystem, its state as {@code key=value} pairs separated by spaces, and
 * the action an operator takes when it is {@link Severity#DEGRADED}. A blank action is stored as null.
 * Summaries carry states and key names only, never a configured value.
 */
@RegisterForReflection
public record DiagnosticLine(String subsystem, String summary, Severity severity, String action) {

    public DiagnosticLine {
        Objects.requireNonNull(subsystem, "subsystem");
        Objects.requireNonNull(summary, "summary");
        Objects.requireNonNull(severity, "severity");
        action = action == null || action.isBlank() ? null : action;
    }

    public enum Severity {
        OK,
        DEGRADED
    }
}
