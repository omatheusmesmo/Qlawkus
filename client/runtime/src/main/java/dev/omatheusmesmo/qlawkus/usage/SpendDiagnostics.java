package dev.omatheusmesmo.qlawkus.usage;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine.Severity;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticsContributor;

/** Says in the startup report whether a spending limit works. Without a limit there is no line. */
@ApplicationScoped
public class SpendDiagnostics implements DiagnosticsContributor {

    private final SpendGate spending;

    @Inject
    SpendDiagnostics(SpendGate spending) {
        this.spending = spending;
    }

    @Override
    public List<DiagnosticLine> lines() {
        return lines(spending.status());
    }

    static List<DiagnosticLine> lines(SpendStatus status) {
        if (!status.complete()) {
            return List.of(new DiagnosticLine("spending", "state=unreadable background=waiting", Severity.DEGRADED,
                    "check the store of the usage totals, or set the limits again on the Overview page of the console"));
        }
        if (status.day().limit() == null && status.month().limit() == null) {
            return List.of();
        }
        if (!status.possible()) {
            return List.of(new DiagnosticLine("spending", "state=not-enforced cause=no-price", Severity.DEGRADED,
                    "set qlawkus.cost.enabled=true and your prices, or remove the limits"));
        }
        if (status.chatStopped() || status.backgroundStopped()) {
            return List.of(new DiagnosticLine("spending",
                    "state=limit-reached background=stopped chat=" + (status.chatStopped() ? "stopped" : "on"),
                    Severity.DEGRADED, "wait for the next period, or raise the limit on the Overview page of the console"));
        }
        return List.of(new DiagnosticLine("spending", "state=within-limit action=" + status.action(), Severity.OK, null));
    }
}
