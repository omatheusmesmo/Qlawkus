package dev.omatheusmesmo.qlawkus.tools.google.drive;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How the gated Drive calls read on an approval card. A file id is opaque, so it is left out. */
final class DriveSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("trashFile", args -> new ApprovalEffect("Approve trashing a Drive file?",
                    "Move a Drive file to the trash", "Trash", "Keep"),
                    args -> new ApprovalEffect("Aprovar mover um arquivo do Drive para a lixeira?",
                            "Mover um arquivo do Drive para a lixeira",
                            "Mover", "Manter"))
            .tool("shareFile", args -> new ApprovalEffect("Approve sharing a Drive file?",
                    "Share a Drive file with " + ApprovalText.plain(args, "email", "someone") + " as "
                            + ApprovalText.plain(args, "role", "reader"),
                    "Share", "Don't share"),
                    args -> new ApprovalEffect("Aprovar o compartilhamento de um arquivo do Drive?",
                            "Compartilhar um arquivo do Drive com " + ApprovalText.plain(args, "email", "alguém")
                                    + " como " + ApprovalText.plain(args, "role", "reader"),
                            "Compartilhar", "Não compartilhar"))
            .build();

    private DriveSummaries() {
    }
}
