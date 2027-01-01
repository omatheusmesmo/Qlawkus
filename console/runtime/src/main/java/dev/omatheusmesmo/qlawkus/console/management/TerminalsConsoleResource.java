package dev.omatheusmesmo.qlawkus.console.management;

import java.time.Instant;
import java.util.List;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.dto.SessionInfo;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.tool.shell.PtySessionManager;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;

/**
 * Interactive terminal sessions across conversations, as a read-only fragment polled by the activity page.
 * Watching opens {@code GET /api/admin/terminals/{id}/stream}; there is no input route.
 */
@Path("/console/activity/terminals")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class TerminalsConsoleResource {

    private final Template terminalsTemplate;
    private final PtySessionManager sessions;
    private final DynamicTaskScheduler tasks;

    public TerminalsConsoleResource(
            @Location("console/activity-terminals.html") Template terminalsTemplate,
            PtySessionManager sessions,
            DynamicTaskScheduler tasks) {
        this.terminalsTemplate = terminalsTemplate;
        this.sessions = sessions;
        this.tasks = tasks;
    }

    @GET
    public TemplateInstance panel() {
        List<TerminalRow> rows = sessions.listSessions().stream()
                .map(info -> row(info, tasks))
                .toList();
        return terminalsTemplate.data("terminals", rows);
    }

    private static TerminalRow row(SessionInfo info, DynamicTaskScheduler tasks) {
        TimeLabel lastActivity = TimeLabel.of(Instant.ofEpochMilli(info.lastActivityMs()), tasks.zone());
        return new TerminalRow(info.sessionId(), info.command(), info.status(), tone(info.status()), lastActivity);
    }

    private static String tone(String status) {
        return switch (status) {
            case "running" -> "run";
            case "exited" -> "ok";
            default -> "err";
        };
    }
}
