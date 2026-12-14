package dev.omatheusmesmo.qlawkus.task;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How the gated scheduled-task calls read on an approval card. */
final class TaskSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("cancelScheduledTask", args -> new ApprovalEffect("Approve cancelling a scheduled task?",
                    "Cancel " + ApprovalText.quoted(args, "taskId", "a scheduled task"), "Cancel", "Keep"))
            .build();

    private TaskSummaries() {
    }
}
