package dev.omatheusmesmo.qlawkus.console.management;

import java.util.Collection;
import java.util.List;

import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;

/**
 * The four counts on the approvals page. A request that was approved counts while it runs and after it ran;
 * a request that failed or needs a review stays in the history and in no tile.
 */
public record ApprovalTally(int pending, int approved, int denied, int expired) {

    public static ApprovalTally of(Collection<ApprovalStatus> statuses) {
        return new ApprovalTally(
                count(statuses, ApprovalStatus.PENDING),
                count(statuses, ApprovalStatus.APPROVED, ApprovalStatus.EXECUTING, ApprovalStatus.EXECUTED),
                count(statuses, ApprovalStatus.DENIED),
                count(statuses, ApprovalStatus.EXPIRED));
    }

    private static int count(Collection<ApprovalStatus> statuses, ApprovalStatus... wanted) {
        List<ApprovalStatus> match = List.of(wanted);
        return (int) statuses.stream().filter(match::contains).count();
    }
}
