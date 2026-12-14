package dev.omatheusmesmo.qlawkus.artifacts;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import org.junit.jupiter.api.Test;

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

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return ArtifactSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
