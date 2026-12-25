package dev.omatheusmesmo.qlawkus.tools.google.gmail;

import com.fasterxml.jackson.databind.JsonNode;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How the gated Gmail calls read on an approval card. The body of a message is never part of it. */
final class GmailSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("sendEmail", args -> new ApprovalEffect("Approve sending an email?", send(args), "Send",
                    "Don't send"),
                    args -> new ApprovalEffect("Aprovar o envio de um e-mail?", sendInPortuguese(args), "Enviar",
                            "Não enviar"))
            .tool("replyToEmail", args -> new ApprovalEffect("Approve sending a reply?",
                    args.path("replyAll").asBoolean(false) ? "Send a reply to everyone on the thread"
                            : "Send a reply to the sender",
                    "Send", "Don't send"),
                    args -> new ApprovalEffect("Aprovar o envio de uma resposta?",
                            args.path("replyAll").asBoolean(false) ? "Enviar uma resposta para todos na conversa"
                                    : "Enviar uma resposta para o remetente",
                            "Enviar", "Não enviar"))
            .tool("trashEmail", args -> new ApprovalEffect("Approve trashing an email?",
                    "Move an email to the trash", "Trash", "Keep"),
                    args -> new ApprovalEffect("Aprovar mover um e-mail para a lixeira?",
                            "Mover um e-mail para a lixeira",
                            "Mover", "Manter"))
            .build();

    private GmailSummaries() {
    }

    private static String send(JsonNode args) {
        return "Send an email to " + ApprovalText.plain(args, "to", "someone") + subject(args);
    }

    private static String sendInPortuguese(JsonNode args) {
        return "Enviar um e-mail para " + ApprovalText.plain(args, "to", "alguém") + subject(args);
    }

    private static String subject(JsonNode args) {
        String subject = ApprovalText.text(args, "subject");
        return subject.isEmpty() ? "" : ": \"" + ApprovalText.clip(subject) + "\"";
    }
}
