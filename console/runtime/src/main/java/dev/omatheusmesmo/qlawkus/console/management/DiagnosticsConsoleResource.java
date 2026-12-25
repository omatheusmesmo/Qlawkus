package dev.omatheusmesmo.qlawkus.console.management;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.ops.StartupReport;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;
import io.smallrye.common.annotation.Blocking;

/** Serves {@code /console/diagnostics}, reading live contributor lines from {@link StartupReport}. */
@Path("/console/diagnostics")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class DiagnosticsConsoleResource {

    private final Template pageTemplate;
    private final Template tableTemplate;
    private final StartupReport startupReport;

    public DiagnosticsConsoleResource(
            @Location("console/diagnostics.html") Template pageTemplate,
            @Location("console/diagnostics-table.html") Template tableTemplate,
            StartupReport startupReport) {
        this.pageTemplate = pageTemplate;
        this.tableTemplate = tableTemplate;
        this.startupReport = startupReport;
    }

    @GET
    @Blocking
    public TemplateInstance page(@HeaderParam("HX-Request") String hxRequest) {
        DiagnosticsSnapshot snapshot = DiagnosticsViews.from(startupReport.collect());
        if ("true".equalsIgnoreCase(hxRequest)) {
            return tableTemplate.data("snapshot", snapshot);
        }
        return pageTemplate
                .data("active", "diagnostics")
                .data("snapshot", snapshot);
    }
}
