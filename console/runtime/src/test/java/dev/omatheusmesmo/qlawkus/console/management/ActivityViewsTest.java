package dev.omatheusmesmo.qlawkus.console.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;

class ActivityViewsTest {

    private static final ZoneId ZONE = ZoneId.of("UTC");
    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    @Test
    void formatsDurationsAcrossUnits() {
        assertEquals("42 ms", ActivityViews.duration(42));
        assertEquals("2.5 s", ActivityViews.duration(2500));
        assertEquals("3m 05s", ActivityViews.duration(185_000));
        assertEquals("1h 02m", ActivityViews.duration(3_720_000));
    }

    @Test
    void matchesPendingApprovalsForCrewAndHeartbeatAndFiltersWaitingOnly() {
        ActivityEntry crew = new ActivityEntry(T0, ActivityKind.CREW, "3f9c2a1b7d4e5f60", "done", 4000,
                "telegram", "qlawkus-crew-3f9c2a1b7d4e5f60");
        ActivityEntry oldBeat = new ActivityEntry(T0.minusSeconds(1800), ActivityKind.HEARTBEAT, "heartbeat", "no_op",
                200, "telegram", "qlawkus-heartbeat");
        ActivityEntry activeBeat = new ActivityEntry(T0.plusSeconds(60), ActivityKind.HEARTBEAT, "heartbeat",
                "observed", 5000, "telegram", "qlawkus-heartbeat");
        ActivityEntry job = new ActivityEntry(T0.plusSeconds(120), ActivityKind.JOB, "memory-review", "ok", 120,
                null, null);

        ApprovalRequest crewPending = approval("11111111111111111111111111111111",
                "qlawkus-crew-3f9c2a1b7d4e5f60-worker", ApprovalStatus.PENDING, T0.minusSeconds(1));
        ApprovalRequest crewApproved = approval("22222222222222222222222222222222",
                "qlawkus-crew-3f9c2a1b7d4e5f60-worker2", ApprovalStatus.EXECUTED, T0.minusSeconds(1));
        ApprovalRequest beatPending = approval("33333333333333333333333333333333",
                "qlawkus-heartbeat", ApprovalStatus.PENDING, T0.plusSeconds(57));

        List<ActivityRow> rows = ActivityViews.rows(List.of(job, activeBeat, crew, oldBeat),
                List.of(crewPending, crewApproved, beatPending), ZONE, true, false);

        assertEquals(4, rows.size());
        assertFalse(rows.get(0).waitingOnYou());
        assertTrue(rows.get(1).waitingOnYou());
        assertEquals("/console/approvals#approval-33333333333333333333333333333333", rows.get(1).approvalHref());
        assertTrue(rows.get(2).waitingOnYou());
        assertEquals("/console/crews/3f9c2a1b7d4e5f60", rows.get(2).crewHref());
        assertEquals("/console/approvals#approval-11111111111111111111111111111111", rows.get(2).approvalHref());
        assertFalse(rows.get(3).waitingOnYou());

        List<ActivityRow> waitingOnly = ActivityViews.rows(List.of(job, activeBeat, crew, oldBeat),
                List.of(crewPending, crewApproved, beatPending), ZONE, false, true);
        assertEquals(2, waitingOnly.size());
        assertTrue(waitingOnly.stream().allMatch(ActivityRow::waitingOnYou));
        assertEquals("heartbeat", waitingOnly.get(0).name());
        assertEquals("3f9c2a1b7d4e5f60", waitingOnly.get(1).name());
        assertNull(waitingOnly.get(1).crewHref());
    }

    @Test
    void manualTaskOutcomesKeepTheirTone() {
        ActivityEntry queued = new ActivityEntry(T0, ActivityKind.SCHEDULED_TASK, "qlawkus-task-1",
                "manual-queued", 50, "telegram", "telegram:42");
        ActivityEntry failed = new ActivityEntry(T0.plusSeconds(1), ActivityKind.SCHEDULED_TASK, "qlawkus-task-2",
                "manual-failed", 50, "telegram", "telegram:42");
        ActivityEntry skipped = new ActivityEntry(T0.plusSeconds(2), ActivityKind.SCHEDULED_TASK, "qlawkus-task-3",
                "manual-skipped", 50, "telegram", "telegram:42");

        List<ActivityRow> rows = ActivityViews.rows(List.of(queued, failed, skipped), List.of(), ZONE, false, false);

        assertEquals("ok", rows.get(0).outcomeTone());
        assertEquals("err", rows.get(1).outcomeTone());
        assertEquals("", rows.get(2).outcomeTone());
    }

    private static ApprovalRequest approval(String id, String memoryId, ApprovalStatus status, Instant createdAt) {
        return new ApprovalRequest(id, "sendEmail", "{}", "hash", "sendEmail {...}", memoryId, "telegram", "42",
                status, createdAt, createdAt.plusSeconds(3600), null, null, null);
    }
}
