package dev.omatheusmesmo.qlawkus.task;

import com.fasterxml.jackson.databind.JsonNode;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How the gated scheduled-task calls read on an approval card. */
final class TaskSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("scheduleTask", args -> new ApprovalEffect("Approve scheduling a task?",
                    "Schedule " + when(args, "in %s minutes", "with cron %s", "for later") + ": " + what(args, "a task"),
                    "Schedule", "Do not schedule"),
                    args -> new ApprovalEffect("Aprovar o agendamento de uma tarefa?",
                            "Agendar " + when(args, "em %s minutos", "com o cron %s", "para depois") + ": "
                                    + what(args, "uma tarefa"),
                            "Agendar", "Não agendar"))
            .tool("cancelScheduledTask", args -> new ApprovalEffect("Approve cancelling a scheduled task?",
                    "Cancel " + ApprovalText.quoted(args, "taskId", "a scheduled task"), "Cancel", "Keep"),
                    args -> new ApprovalEffect("Aprovar o cancelamento de uma tarefa agendada?",
                            "Cancelar " + ApprovalText.quoted(args, "taskId", "uma tarefa agendada"),
                            "Cancelar", "Manter"))
            .build();

    private TaskSummaries() {
    }

    private static String when(JsonNode args, String minutes, String cron, String unknown) {
        String inMinutes = ApprovalText.plain(args, "inMinutes", "");
        if (!inMinutes.isEmpty()) {
            return minutes.formatted(inMinutes);
        }
        String expression = ApprovalText.plain(args, "cron", "");
        return expression.isEmpty() ? unknown : cron.formatted(expression);
    }

    private static String what(JsonNode args, String unknown) {
        return ApprovalText.whole(args, "task", ApprovalText.quoted(args, "crewTemplate", unknown));
    }
}
