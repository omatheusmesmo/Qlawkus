package dev.omatheusmesmo.qlawkus.tools.brag;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How a gated achievement deletion reads on an approval card. */
final class BragSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("deleteAchievement", args -> new ApprovalEffect("Approve deleting an achievement?",
                    "Delete the career achievement number " + ApprovalText.plain(args, "id", "(unknown)"),
                    "Delete", "Keep"))
            .build();

    private BragSummaries() {
    }
}
