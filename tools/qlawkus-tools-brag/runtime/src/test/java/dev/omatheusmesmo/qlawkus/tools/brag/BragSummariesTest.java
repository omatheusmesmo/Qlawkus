package dev.omatheusmesmo.qlawkus.tools.brag;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import org.junit.jupiter.api.Test;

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

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return BragSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
