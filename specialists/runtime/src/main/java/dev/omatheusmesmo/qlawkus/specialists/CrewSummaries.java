package dev.omatheusmesmo.qlawkus.specialists;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How a gated crew worker cancellation reads on an approval card. */
final class CrewSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("cancelWorker", args -> new ApprovalEffect("Approve cancelling a crew worker?",
                    "Cancel the worker " + ApprovalText.quoted(args, "worker", "a worker") + " of the crew "
                            + ApprovalText.quoted(args, "id", "a crew"), "Cancel", "Keep running"))
            .build();

    private CrewSummaries() {
    }
}
