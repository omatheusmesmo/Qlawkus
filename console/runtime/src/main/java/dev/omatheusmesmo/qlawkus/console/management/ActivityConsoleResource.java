package dev.omatheusmesmo.qlawkus.console.management;

import java.util.List;
import java.util.Locale;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityQuery;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStore;
import dev.omatheusmesmo.qlawkus.console.ConsoleNavigation;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;

/**
 * Read-only timeline of everything the agent ran in the background (scheduled tasks, heartbeat
 * beats, routines, crews, and nightly jobs), with filters and links to pending approvals.
 */
@Path("/console/activity")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class ActivityConsoleResource {

    private static final int DISPLAY_LIMIT = 100;
    private static final int SCAN_LIMIT = ActivityQuery.MAX_LIMIT;

    private final Template activityTemplate;
    private final Template rowsTemplate;
    private final ActivityLog activityLog;
    private final ApprovalStore approvalStore;
    private final DynamicTaskScheduler tasks;
    private final ConsoleNavigation navigation;

    public ActivityConsoleResource(
            @Location("console/activity.html") Template activityTemplate,
            @Location("console/activity-rows.html") Template rowsTemplate,
            ActivityLog activityLog,
            ApprovalStore approvalStore,
            DynamicTaskScheduler tasks,
            ConsoleNavigation navigation) {
        this.activityTemplate = activityTemplate;
        this.rowsTemplate = rowsTemplate;
        this.activityLog = activityLog;
        this.approvalStore = approvalStore;
        this.tasks = tasks;
        this.navigation = navigation;
    }

    @GET
    public TemplateInstance page(
            @QueryParam("kind") String kindParam,
            @QueryParam("outcome") String outcomeParam,
            @QueryParam("waiting") String waitingParam,
            @HeaderParam("HX-Request") String hxRequest) {
        ActivityKind selectedKind = parseKind(kindParam);
        String selectedOutcome = normalize(outcomeParam);
        boolean waitingOnly = isTruthy(waitingParam);

        int fetchLimit = waitingOnly ? SCAN_LIMIT : DISPLAY_LIMIT;
        List<ActivityEntry> filtered = activityLog.recent(new ActivityQuery(selectedKind, selectedOutcome, fetchLimit));
        List<ApprovalRequest> approvals = approvalStore.list();
        List<ActivityRow> rows = ActivityViews.rows(filtered, approvals, tasks.zone(),
                navigation.hasFeature("crews"), waitingOnly);
        if (rows.size() > DISPLAY_LIMIT) {
            rows = rows.subList(0, DISPLAY_LIMIT);
        }

        if ("true".equalsIgnoreCase(hxRequest)) {
            return rowsTemplate.data("rows", rows);
        }

        List<ActivityEntry> allRecent = activityLog.recent(ActivityQuery.all(SCAN_LIMIT));
        return activityTemplate
                .data("active", "activity")
                .data("rows", rows)
                .data("kindOptions", ActivityViews.kindOptions(selectedKind))
                .data("outcomeOptions", ActivityViews.outcomeOptions(allRecent, selectedOutcome))
                .data("waitingOnly", waitingOnly)
                .data("taskZone", tasks.zone().getId());
    }

    private static ActivityKind parseKind(String value) {
        String normalized = normalize(value);
        if (normalized == null) {
            return null;
        }
        try {
            return ActivityKind.valueOf(normalized.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean isTruthy(String value) {
        if (value == null) {
            return false;
        }
        String normalized = value.strip().toLowerCase(Locale.ROOT);
        return "true".equals(normalized) || "on".equals(normalized) || "1".equals(normalized);
    }
}
