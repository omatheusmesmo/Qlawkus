package dev.omatheusmesmo.qlawkus.artifacts;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;

/** How a gated file send reads on an approval card. The artifact's name is not read, only the chat it goes to. */
final class ArtifactSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("sendArtifact", args -> new ApprovalEffect("Approve sending a file?",
                    "Send a generated file to this chat", "Send", "Don't send"),
                    args -> new ApprovalEffect("Aprovar o envio de um arquivo?",
                            "Enviar um arquivo gerado para este chat",
                            "Enviar", "Não enviar"))
            .build();

    private ArtifactSummaries() {
    }
}
