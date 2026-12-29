package dev.omatheusmesmo.qlawkus.specialists;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How creating a specialist reads on an approval card. */
final class SpecialistSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("createSpecialist", args -> new ApprovalEffect("Approve creating a specialist?",
                    "Create " + ApprovalText.quoted(args, "id", "a specialist") + " with the instructions "
                            + ApprovalText.whole(args, "instructions", "(none)"),
                    "Create", "Do not create"),
                    args -> new ApprovalEffect("Aprovar a criação de um especialista?",
                            "Criar " + ApprovalText.quoted(args, "id", "um especialista") + " com as instruções "
                                    + ApprovalText.whole(args, "instructions", "(nenhuma)"),
                            "Criar", "Não criar"))
            .build();

    private SpecialistSummaries() {
    }
}
