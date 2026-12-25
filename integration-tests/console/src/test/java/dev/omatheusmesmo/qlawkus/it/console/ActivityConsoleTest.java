package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import java.time.Instant;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStore;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class ActivityConsoleTest {

    @Inject
    ActivityLog activityLog;

    @Inject
    ApprovalStore approvalStore;

    @Test
    void pageRequiresAuthentication() {
        ConsoleAuth.assertRequiresLogin("/console/activity");
    }

    @Test
    void rendersTimelineFiltersAndWaitingOnYouLinkWithoutLeakingText() {
        Instant now = Instant.now();
        String taskId = "qlawkus-task-" + UUID.randomUUID();
        String crewId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String approvalId = UUID.randomUUID().toString().replace("-", "");

        activityLog.record(new ActivityEntry(now.minusSeconds(20), ActivityKind.JOB, "memory-review", "ok",
                125, null, null));
        activityLog.record(new ActivityEntry(now.minusSeconds(10), ActivityKind.SCHEDULED_TASK, taskId, "queued",
                950, "telegram", "telegram:42"));
        activityLog.record(new ActivityEntry(now, ActivityKind.CREW, crewId, "partial", 3200, "discord",
                "qlawkus-crew-" + crewId));
        approvalStore.create(new ApprovalRequest(approvalId, "sendEmail", "{\"body\":\"secret\"}", "hash",
                "sendEmail {...}", "qlawkus-crew-" + crewId + "-worker", "discord", "99",
                ApprovalStatus.PENDING, now.minusSeconds(1), now.plusSeconds(3600), null, null, null));

        ConsoleAuth.session().when().get("/console/activity").then()
                .statusCode(200)
                .body(containsString("<h1>Activity</h1>"))
                .body(containsString("href=\"/console/activity\""))
                .body(containsString(taskId))
                .body(containsString(crewId))
                .body(containsString("memory-review"))
                .body(containsString("Waiting on you"))
                .body(containsString("data-waiting=\"true\""))
                .body(containsString("/console/approvals#approval-" + approvalId))
                .body(not(containsString("secret")));

        ConsoleAuth.session().when().get("/console/activity?kind=CREW").then()
                .statusCode(200)
                .body(containsString(crewId))
                .body(not(containsString(taskId)));

        ConsoleAuth.session().when().get("/console/activity?outcome=ok").then()
                .statusCode(200)
                .body(containsString("memory-review"))
                .body(not(containsString(crewId)));

        ConsoleAuth.session()
                .header("HX-Request", "true")
                .when().get("/console/activity?waiting=true").then()
                .statusCode(200)
                .body(not(containsString("<html")))
                .body(containsString(crewId))
                .body(not(containsString(taskId)))
                .body(not(containsString("memory-review")));
    }
}
