package dev.omatheusmesmo.qlawkus.session;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How a message to another session reads on an approval card. */
final class SessionSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool(SessionMessageTool.SEND, args -> new ApprovalEffect("Approve a message to another session?",
                    "Tell the session " + ApprovalText.plain(args, "session", "it chooses")
                            + (args.path("expectReply").asBoolean(false) ? " (expecting a reply)" : "") + ": "
                            + ApprovalText.whole(args, "message", "nothing"),
                    "Send", "Do not send"),
                    args -> new ApprovalEffect("Aprovar uma mensagem para outra sessão?",
                            "Dizer à sessão " + ApprovalText.plain(args, "session", "que ele escolher")
                                    + (args.path("expectReply").asBoolean(false) ? " (esperando resposta)" : "") + ": "
                                    + ApprovalText.whole(args, "message", "nada"),
                            "Enviar", "Não enviar"))
            .build();

    private SessionSummaries() {
    }
}
