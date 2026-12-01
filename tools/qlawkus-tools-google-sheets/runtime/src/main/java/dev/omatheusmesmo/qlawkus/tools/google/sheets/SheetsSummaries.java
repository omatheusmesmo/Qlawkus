package dev.omatheusmesmo.qlawkus.tools.google.sheets;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How the gated Sheets calls read on an approval card. The values being written are never part of it. */
final class SheetsSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("writeSheet", args -> new ApprovalEffect("Approve writing to a spreadsheet?",
                    "Overwrite " + ApprovalText.plain(args, "range", "a range") + " in a spreadsheet", "Write",
                    "Don't write"))
            .tool("updateCell", args -> new ApprovalEffect("Approve changing a spreadsheet?",
                    "Change the cell " + ApprovalText.plain(args, "cell", "a cell") + " in a spreadsheet", "Change",
                    "Don't change"))
            .tool("appendRows", args -> new ApprovalEffect("Approve adding rows to a spreadsheet?",
                    "Add rows to " + ApprovalText.plain(args, "range", "a table") + " in a spreadsheet", "Add",
                    "Don't add"))
            .build();

    private SheetsSummaries() {
    }
}
