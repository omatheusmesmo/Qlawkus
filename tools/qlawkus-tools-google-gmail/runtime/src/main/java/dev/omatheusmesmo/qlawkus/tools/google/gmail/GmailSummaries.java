package dev.omatheusmesmo.qlawkus.tools.google.gmail;

import com.fasterxml.jackson.databind.JsonNode;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How the gated Gmail calls read on an approval card. The body of a message is never part of it. */
final class GmailSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("sendEmail", args -> new ApprovalEffect("Approve sending an email?", send(args), "Send",
                    "Don't send"))
            .tool("replyToEmail", args -> new ApprovalEffect("Approve sending a reply?",
                    args.path("replyAll").asBoolean(false) ? "Send a reply to everyone on the thread"
                            : "Send a reply to the sender",
                    "Send", "Don't send"))
            .tool("trashEmail", args -> new ApprovalEffect("Approve trashing an email?",
                    "Move an email to the trash", "Trash", "Keep"))
            .build();

    private GmailSummaries() {
    }

    private static String send(JsonNode args) {
        String subject = ApprovalText.text(args, "subject");
        return "Send an email to " + ApprovalText.plain(args, "to", "someone")
                + (subject.isEmpty() ? "" : ": \"" + ApprovalText.clip(subject) + "\"");
    }
}
