package dev.omatheusmesmo.qlawkus.ops.security;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticsContributor;

/**
 * The {@code security} line of the startup report. It is never degraded, because nothing is broken, and it carries counts
 * alone: the model reads these lines with {@code checkMyHealth}, and text that steers the model has no use for a list of
 * the weak spots. The owner reads the findings in the log, the console and the admin API.
 */
@ApplicationScoped
public class SecurityDiagnostics implements DiagnosticsContributor {

    private final SecurityReport report;

    @Inject
    SecurityDiagnostics(SecurityReport report) {
        this.report = report;
    }

    @Override
    public List<DiagnosticLine> lines() {
        List<SecurityFinding> findings = report.findings();
        long acknowledged = findings.stream().filter(SecurityFinding::acknowledged).count();
        return List.of(new DiagnosticLine("security", "findings=%d acknowledged=%d".formatted(findings.size(), acknowledged),
                DiagnosticLine.Severity.OK, null));
    }

    @Override
    public List<String> warnings() {
        return report.findings().stream().filter(finding -> !finding.acknowledged()).map(SecurityFinding::warning).toList();
    }
}
