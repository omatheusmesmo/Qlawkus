package dev.omatheusmesmo.qlawkus.console.management;

/** View model for one subsystem row on {@code /console/diagnostics}. */
public record DiagnosticRow(
        String subsystem,
        String state,
        boolean degraded,
        String summary,
        String action,
        String actionHref,
        String actionLabel) {
}
