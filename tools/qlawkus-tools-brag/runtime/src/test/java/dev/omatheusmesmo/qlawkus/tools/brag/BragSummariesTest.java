package dev.omatheusmesmo.qlawkus.tools.brag;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;

class BragSummariesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void deletingAnAchievementNamesItsNumber() throws Exception {
        ApprovalEffect effect = describe("deleteAchievement", "{\"id\":12}");

        assertEquals("Approve deleting an achievement?", effect.title());
        assertEquals("Delete the career achievement number 12", effect.summary());
        assertEquals("Delete", effect.approveLabel());
        assertEquals("Keep", effect.denyLabel());
    }

    @Test
    void aPortugueseConversationReadsTheCardInPortuguese() throws Exception {
        assertPortuguese("deleteAchievement", "{\"id\":7}",
                new ApprovalEffect("Aprovar a exclusão de uma conquista?",
                        "Excluir a conquista de carreira número 7", "Excluir", "Manter"));
    }

    private static void assertPortuguese(String tool, String arguments, ApprovalEffect expected) throws Exception {
        assertEquals(expected, BragSummaries.TABLE.describe(tool, JSON.readTree(arguments), "pt").orElseThrow());
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return BragSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
