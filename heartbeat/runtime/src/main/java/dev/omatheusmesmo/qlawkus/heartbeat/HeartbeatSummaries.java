package dev.omatheusmesmo.qlawkus.heartbeat;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How a change of the heartbeat reads on an approval card. */
final class HeartbeatSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("configureHeartbeat", args -> new ApprovalEffect("Approve changing the heartbeat?",
                    "Set enabled to " + ApprovalText.plain(args, "enabled", "the same") + ", minutes to "
                            + ApprovalText.plain(args, "intervalMinutes", "the same") + ", alerts to "
                            + ApprovalText.plain(args, "provider", "the same") + ", checklist to "
                            + ApprovalText.whole(args, "prompt", "the same"),
                    "Change", "Keep"),
                    args -> new ApprovalEffect("Aprovar a mudança do heartbeat?",
                            "Mudar ativo para " + ApprovalText.plain(args, "enabled", "o mesmo") + ", minutos para "
                                    + ApprovalText.plain(args, "intervalMinutes", "o mesmo") + ", avisos para "
                                    + ApprovalText.plain(args, "provider", "o mesmo") + ", lista para "
                                    + ApprovalText.whole(args, "prompt", "a mesma"),
                            "Mudar", "Manter"))
            .build();

    private HeartbeatSummaries() {
    }
}
