package dev.omatheusmesmo.qlawkus.rest;

import java.util.List;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.StartupReport;
import io.quarkus.security.Authenticated;

/**
 * The startup report as JSON: what each subsystem runs with and which of them are degraded, the same lines
 * the boot logs. Read-only; the values are states and names, never secrets.
 */
@Path("/api/admin/diagnostics")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class DiagnosticsAdminResource {

    private final StartupReport report;

    @Inject
    DiagnosticsAdminResource(StartupReport report) {
        this.report = report;
    }

    @GET
    public List<DiagnosticLine> diagnostics() {
        return report.collect();
    }
}
