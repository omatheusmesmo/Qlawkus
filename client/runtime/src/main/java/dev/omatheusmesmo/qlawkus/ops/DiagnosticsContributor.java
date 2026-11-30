package dev.omatheusmesmo.qlawkus.ops;

import java.util.List;

/**
 * Implemented by each subsystem that reports its state in the startup report and at
 * {@code GET /api/admin/diagnostics}. A contributor that throws is reported as unknown, never as a failed boot.
 */
public interface DiagnosticsContributor {

    List<DiagnosticLine> lines();
}
