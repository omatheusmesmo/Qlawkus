package dev.omatheusmesmo.qlawkus.console;

import java.util.List;

import jakarta.enterprise.inject.Instance;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.cognition.StartupThought;
import dev.omatheusmesmo.qlawkus.console.management.FirstTasks;
import dev.omatheusmesmo.qlawkus.console.management.ReadinessSource;
import dev.omatheusmesmo.qlawkus.console.onboarding.SetupState;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.StartupReport;
import io.quarkus.logging.Log;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;
import io.smallrye.common.annotation.Blocking;

/**
 * Serves the Qlawkus admin console: a server-rendered landing frame and a live status fragment
 * that HTMX polls. The whole resource sits behind {@link Authenticated}, reusing the app's
 * configured mechanism (Basic + Argon2id admin), so the console carries no auth of its own.
 *
 * <p>
 * This is the C0 scaffold: the frame and the live-refresh loop, ready for the management
 * screens (memory, skills, config, scheduling) to slot in.
 */
@Path("/console")
@Authenticated
public class ConsoleResource {

    private final Template index;
    private final Template status;
    private final ConsoleStatus consoleStatus;
    private final SetupState setupState;
    private final List<ObservabilityLink> observabilityLinks;
    private final Instance<ReadinessSource> readiness;
    private final StartupReport startupReport;
    private final StartupThought startupThought;
    private final FirstTasks firstTasks;

    public ConsoleResource(@Location("console/index.html") Template index,
            @Location("console/status.html") Template status,
            ConsoleStatus consoleStatus,
            SetupState setupState,
            ConsoleConfig config,
            Instance<ReadinessSource> readiness,
            StartupReport startupReport,
            StartupThought startupThought,
            FirstTasks firstTasks) {
        this.index = index;
        this.status = status;
        this.consoleStatus = consoleStatus;
        this.setupState = setupState;
        this.observabilityLinks = ObservabilityLinks.from(config.grafanaUrl());
        this.readiness = readiness;
        this.startupReport = startupReport;
        this.startupThought = startupThought;
        this.firstTasks = firstTasks;
    }

    @GET
    @Blocking
    @Produces(MediaType.TEXT_HTML)
    public TemplateInstance index() {
        boolean needsSetup = setupState.needsSetup();
        return index
                .data("active", "overview")
                .data("needsSetup", needsSetup)
                .data("firstTasks", needsSetup ? List.of() : firstTasks.open())
                .data("degradedCount", degradedCount())
                .data("thought", startupThought.enabled())
                .data("health", readiness.isResolvable() && readiness.get().available())
                .data("observability", observabilityLinks);
    }

    private int degradedCount() {
        try {
            return (int) startupReport.collect().stream()
                    .filter(line -> line.severity() == DiagnosticLine.Severity.DEGRADED)
                    .count();
        } catch (RuntimeException e) {
            Log.warnf("Overview could not read the startup report, so the degraded banner is hidden: %s",
                    e.getClass().getSimpleName());
            return 0;
        }
    }

    @GET
    @Path("/status")
    @Produces(MediaType.TEXT_HTML)
    public TemplateInstance status() {
        ConsoleStatus.Snapshot snapshot = consoleStatus.snapshot();
        return status
                .data("version", snapshot.version())
                .data("posture", snapshot.posture())
                .data("capabilities", snapshot.capabilities())
                .data("serverTime", snapshot.serverTime());
    }
}
