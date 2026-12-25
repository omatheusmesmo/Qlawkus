package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;

class CrewSummariesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void cancellingAWorkerNamesTheWorkerAndTheCrew() throws Exception {
        ApprovalEffect effect = describe("cancelWorker", "{\"id\":\"crew-7\",\"worker\":\"researcher\"}");

        assertEquals("Approve cancelling a crew worker?", effect.title());
        assertEquals("Cancel the worker \"researcher\" of the crew \"crew-7\"", effect.summary());
        assertEquals("Cancel", effect.approveLabel());
        assertEquals("Keep running", effect.denyLabel());
    }

    @Test
    void aPortugueseConversationReadsTheCardInPortuguese() throws Exception {
        assertPortuguese("cancelWorker", "{\"worker\":\"reader\",\"id\":\"crew-1\"}",
                new ApprovalEffect("Aprovar o cancelamento de um worker da crew?",
                        "Cancelar o worker \"reader\" da crew \"crew-1\"", "Cancelar", "Deixar rodando"));
    }

    private static void assertPortuguese(String tool, String arguments, ApprovalEffect expected) throws Exception {
        assertEquals(expected, CrewSummaries.TABLE.describe(tool, JSON.readTree(arguments), "pt").orElseThrow());
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return CrewSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
