package dev.omatheusmesmo.qlawkus.artifacts;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;

class ArtifactSummariesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void sendingAFileSaysItGoesToThisChat() throws Exception {
        ApprovalEffect effect = describe("sendArtifact", "{\"artifactId\":\"artifact-example\"}");

        assertEquals("Approve sending a file?", effect.title());
        assertEquals("Send a generated file to this chat", effect.summary());
        assertEquals("Send", effect.approveLabel());
        assertEquals("Don't send", effect.denyLabel());
    }

    @Test
    void aPortugueseConversationReadsTheCardInPortuguese() throws Exception {
        assertPortuguese("sendArtifact", "{}",
                new ApprovalEffect("Aprovar o envio de um arquivo?",
                        "Enviar um arquivo gerado para este chat", "Enviar", "Não enviar"));
    }

    private static void assertPortuguese(String tool, String arguments, ApprovalEffect expected) throws Exception {
        assertEquals(expected, ArtifactSummaries.TABLE.describe(tool, JSON.readTree(arguments), "pt").orElseThrow());
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return ArtifactSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
