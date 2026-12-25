package dev.omatheusmesmo.qlawkus.tools.google.sheets;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How the gated Sheets calls read on an approval card. The values being written are never part of it. */
final class SheetsSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("writeSheet", args -> new ApprovalEffect("Approve writing to a spreadsheet?",
                    "Overwrite " + ApprovalText.plain(args, "range", "a range") + " in a spreadsheet", "Write",
                    "Don't write"),
                    args -> new ApprovalEffect("Aprovar a escrita em uma planilha?",
                            "Sobrescrever " + ApprovalText.plain(args, "range", "um intervalo") + " em uma planilha",
                            "Escrever", "Não escrever"))
            .tool("updateCell", args -> new ApprovalEffect("Approve changing a spreadsheet?",
                    "Change the cell " + ApprovalText.plain(args, "cell", "a cell") + " in a spreadsheet", "Change",
                    "Don't change"),
                    args -> new ApprovalEffect("Aprovar a mudança de uma planilha?",
                            "Mudar a célula " + ApprovalText.plain(args, "cell", "indicada") + " em uma planilha",
                            "Mudar", "Não mudar"))
            .tool("appendRows", args -> new ApprovalEffect("Approve adding rows to a spreadsheet?",
                    "Add rows to " + ApprovalText.plain(args, "range", "a table") + " in a spreadsheet", "Add",
                    "Don't add"),
                    args -> new ApprovalEffect("Aprovar a adição de linhas a uma planilha?",
                            "Adicionar linhas em " + ApprovalText.plain(args, "range", "uma tabela") + " em uma planilha",
                            "Adicionar", "Não adicionar"))
            .build();

    private SheetsSummaries() {
    }
}
