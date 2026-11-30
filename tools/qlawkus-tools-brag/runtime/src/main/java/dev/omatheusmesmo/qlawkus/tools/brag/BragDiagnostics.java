package dev.omatheusmesmo.qlawkus.tools.brag;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticsContributor;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;

@ApplicationScoped
public class BragDiagnostics implements DiagnosticsContributor {

    private static final String ACTION =
            "Brag datasource not configured: set QUARKUS_DATASOURCE_BRAG_JDBC_URL with its username and password.";

    private final BragConfig config;
    private final BragDatabase database;

    @Inject
    BragDiagnostics(BragConfig config, BragDatabase database) {
        this.config = config;
        this.database = database;
    }

    @Override
    public List<DiagnosticLine> lines() {
        if (!config.enabled()) {
            return List.of(new DiagnosticLine("brag", "enabled=false", DiagnosticLine.Severity.OK, null));
        }
        if (database.isActive()) {
            return List.of(new DiagnosticLine("brag", "enabled=true datasource=on", DiagnosticLine.Severity.OK, null));
        }
        return List.of(
                new DiagnosticLine("brag", "enabled=true datasource=off", DiagnosticLine.Severity.DEGRADED, ACTION));
    }
}
