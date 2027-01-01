package dev.omatheusmesmo.qlawkus.console.management;

import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.APPROVED;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.CLOSED;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.DENIED;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.EXECUTED;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.EXECUTING;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.EXPIRED;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.FAILED;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.NEEDS_REVIEW;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.PENDING;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class ApprovalTallyTest {

    @Test
    void approvedCountsARequestWhileItRunsAndAfterItRan() {
        ApprovalTally tally = ApprovalTally.of(List.of(APPROVED, EXECUTING, EXECUTED, PENDING, DENIED, EXPIRED));

        assertEquals(new ApprovalTally(1, 3, 1, 1), tally);
    }

    @Test
    void failedAndReviewRequestsAreInTheHistoryButInNoTile() {
        assertEquals(new ApprovalTally(0, 0, 0, 0), ApprovalTally.of(List.of(FAILED, NEEDS_REVIEW, CLOSED)));
    }

    @Test
    void anEmptyQueueCountsNothing() {
        assertEquals(new ApprovalTally(0, 0, 0, 0), ApprovalTally.of(List.of()));
    }
}
