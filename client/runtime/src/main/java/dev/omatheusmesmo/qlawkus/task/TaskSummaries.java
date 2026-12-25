package dev.omatheusmesmo.qlawkus.task;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How the gated scheduled-task calls read on an approval card. */
final class TaskSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("cancelScheduledTask", args -> new ApprovalEffect("Approve cancelling a scheduled task?",
                    "Cancel " + ApprovalText.quoted(args, "taskId", "a scheduled task"), "Cancel", "Keep"),
                    args -> new ApprovalEffect("Aprovar o cancelamento de uma tarefa agendada?",
                            "Cancelar " + ApprovalText.quoted(args, "taskId", "uma tarefa agendada"),
                            "Cancelar", "Manter"))
            .build();

    private TaskSummaries() {
    }
}
