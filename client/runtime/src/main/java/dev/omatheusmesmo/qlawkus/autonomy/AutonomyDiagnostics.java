package dev.omatheusmesmo.qlawkus.autonomy;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine.Severity;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticsContributor;

/** Says in the startup report that a pause outlived the restart, which is easy to forget. */
@ApplicationScoped
public class AutonomyDiagnostics implements DiagnosticsContributor {

    private static final String RESUME = "write /pause off in the chat to let scheduled work run";

    private final AutonomyPause pause;

    @Inject
    AutonomyDiagnostics(AutonomyPause pause) {
        this.pause = pause;
    }

    @Override
    public List<DiagnosticLine> lines() {
        return List.of(line(pause.status()));
    }

    static DiagnosticLine line(AutonomyStatus status) {
        if (!status.paused()) {
            return new DiagnosticLine("autonomy", "state=running", Severity.OK, null);
        }
        String summary = status.unreadable() ? "state=paused cause=unreadable-state" : "state=paused since=" + status.since();
        return new DiagnosticLine("autonomy", summary, Severity.DEGRADED, RESUME);
    }
}
