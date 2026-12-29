package dev.omatheusmesmo.qlawkus.guard.canary;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine.Severity;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticsContributor;

/** Reports an alarm of the last days as degraded, which is also what puts the banner on the console overview. */
@ApplicationScoped
public class CanaryDiagnostics implements DiagnosticsContributor {

    private static final Duration REPORTED_FOR = Duration.ofDays(7);
    private static final String ACTION = "Something tried to send the planted secret out and was stopped. Look for what the "
            + "agent read in that conversation before it (Activity, guard.canary.tripped). This clears after 7 days.";

    private final Canary canary;
    private final CanaryAlarm alarm;

    @Inject
    public CanaryDiagnostics(Canary canary, CanaryAlarm alarm) {
        this.canary = canary;
        this.alarm = alarm;
    }

    @Override
    public List<DiagnosticLine> lines() {
        if (!canary.enabled()) {
            return List.of(new DiagnosticLine("canary", "enabled=false", Severity.OK, null));
        }
        List<ActivityEntry> trips = alarm.tripsSince(Instant.now().minus(REPORTED_FOR));
        if (trips.isEmpty()) {
            return List.of(new DiagnosticLine("canary", "enabled=true trips=0", Severity.OK, null));
        }
        ActivityEntry last = trips.getFirst();
        return List.of(new DiagnosticLine("canary", "enabled=true trips=%d last=%s exit=%s".formatted(trips.size(),
                last.when(), last.destination()), Severity.DEGRADED, ACTION));
    }
}
