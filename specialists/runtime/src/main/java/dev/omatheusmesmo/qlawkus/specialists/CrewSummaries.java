package dev.omatheusmesmo.qlawkus.specialists;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How a gated crew worker cancellation reads on an approval card. */
final class CrewSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("cancelWorker", args -> new ApprovalEffect("Approve cancelling a crew worker?",
                    "Cancel the worker " + ApprovalText.quoted(args, "worker", "a worker") + " of the crew "
                            + ApprovalText.quoted(args, "id", "a crew"),
                    "Cancel", "Keep running"),
                    args -> new ApprovalEffect("Aprovar o cancelamento de um worker da crew?",
                            "Cancelar o worker " + ApprovalText.quoted(args, "worker", "sem nome")
                                    + " da crew " + ApprovalText.quoted(args, "id", "sem nome"),
                            "Cancelar", "Deixar rodando"))
            .build();

    private CrewSummaries() {
    }
}
