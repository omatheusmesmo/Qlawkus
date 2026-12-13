package dev.omatheusmesmo.qlawkus.console.management;

import java.util.List;

/** Snapshot of all subsystem diagnostics rendered by {@code /console/diagnostics}. */
public record DiagnosticsSnapshot(List<DiagnosticRow> rows, int degradedCount, int totalCount) {
}
