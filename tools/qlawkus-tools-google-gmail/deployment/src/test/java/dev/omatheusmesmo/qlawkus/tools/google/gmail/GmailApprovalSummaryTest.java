package dev.omatheusmesmo.qlawkus.tools.google.gmail;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;

class GmailApprovalSummaryTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void sendingAnEmailNamesTheRecipientAndSubjectButNeverTheBody() throws Exception {
        ApprovalEffect effect = describe("sendEmail",
                "{\"to\":\"ana@example.com\",\"subject\":\"Proposal\",\"body\":\"the password is SECRET-123\"}");

        assertEquals("Approve sending an email?", effect.title());
        assertEquals("Send an email to ana@example.com: \"Proposal\"", effect.summary());
        assertEquals("Send", effect.approveLabel());
        assertEquals("Don't send", effect.denyLabel());
        assertFalse(effect.summary().contains("SECRET"));
    }

    @Test
    void aLongSubjectIsCut() throws Exception {
        ApprovalEffect effect = describe("sendEmail",
                "{\"to\":\"ana@example.com\",\"subject\":\"" + "s".repeat(1000) + "\"}");

        assertTrue(effect.summary().length() < 160, effect.summary());
    }

    @Test
    void replyingNamesWhoGetsIt() throws Exception {
        assertEquals("Send a reply to the sender",
                describe("replyToEmail", "{\"messageId\":\"m1\",\"body\":\"SECRET\"}").summary());
        assertEquals("Send a reply to everyone on the thread",
                describe("replyToEmail", "{\"messageId\":\"m1\",\"replyAll\":true,\"body\":\"x\"}").summary());
    }

    @Test
    void trashingAnEmailOffersTrashOrKeep() throws Exception {
        ApprovalEffect effect = describe("trashEmail", "{\"messageId\":\"m1\"}");

        assertEquals("Approve trashing an email?", effect.title());
        assertEquals("Move an email to the trash", effect.summary());
        assertEquals("Trash", effect.approveLabel());
        assertEquals("Keep", effect.denyLabel());
    }

    @Test
    void anotherToolIsNotDescribed() throws Exception {
        assertEquals(Optional.empty(), GmailSummaries.TABLE.describe("listEmails", JSON.readTree("{}")));
    }

    @Test
    void aPortugueseConversationReadsTheCardInPortuguese() throws Exception {
        assertPortuguese("sendEmail", "{\"to\":\"ana@example.com\",\"subject\":\"Example\"}",
                new ApprovalEffect("Aprovar o envio de um e-mail?",
                        "Enviar um e-mail para ana@example.com: \"Example\"", "Enviar", "Não enviar"));
        assertPortuguese("replyToEmail", "{\"replyAll\":true}",
                new ApprovalEffect("Aprovar o envio de uma resposta?",
                        "Enviar uma resposta para todos na conversa", "Enviar", "Não enviar"));
        assertPortuguese("trashEmail", "{}",
                new ApprovalEffect("Aprovar mover um e-mail para a lixeira?",
                        "Mover um e-mail para a lixeira", "Mover", "Manter"));
    }

    private static void assertPortuguese(String tool, String arguments, ApprovalEffect expected) throws Exception {
        assertEquals(expected, GmailSummaries.TABLE.describe(tool, JSON.readTree(arguments), "pt").orElseThrow());
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return GmailSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
