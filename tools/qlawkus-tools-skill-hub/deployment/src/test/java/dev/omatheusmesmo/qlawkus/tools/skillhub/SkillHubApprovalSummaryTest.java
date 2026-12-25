package dev.omatheusmesmo.qlawkus.tools.skillhub;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;

class SkillHubApprovalSummaryTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void installingASkillNamesItsSource() throws Exception {
        ApprovalEffect effect = describe("installSkill", "{\"source\":\"acme/release-notes\",\"confirm\":true}");

        assertEquals("Approve installing a skill?", effect.title());
        assertEquals("Install the skill \"acme/release-notes\"", effect.summary());
        assertEquals("Install", effect.approveLabel());
        assertEquals("Don't install", effect.denyLabel());
    }

    @Test
    void installingFromPastedTextNeverShowsTheText() throws Exception {
        ApprovalEffect effect = describe("installSkillFromText", "{\"text\":\"---\\nname: x\\n---\\nSECRET-123\"}");

        assertEquals("Install a skill from pasted text", effect.summary());
        assertFalse(effect.summary().contains("SECRET"));
    }

    @Test
    void installingSeveralNamesThemAndTheirSource() throws Exception {
        ApprovalEffect effect = describe("installSkillsFromSource",
                "{\"source\":\"https://github.com/acme/skills\",\"skills\":\"a,b\"}");

        assertEquals("Install the skills \"a,b\" from \"https://github.com/acme/skills\"", effect.summary());
    }

    @Test
    void updatingAndPublishingNameTheSkill() throws Exception {
        assertEquals("Update the skill \"backup\" from its source",
                describe("updateSkill", "{\"name\":\"backup\"}").summary());
        ApprovalEffect publish = describe("publishSkill", "{\"name\":\"backup\"}");
        assertEquals("Approve publishing a skill?", publish.title());
        assertEquals("Publish the skill \"backup\" to the hub", publish.summary());
        assertEquals("Publish", publish.approveLabel());
        assertEquals("Don't publish", publish.denyLabel());
    }

    @Test
    void aLongSourceIsCut() throws Exception {
        ApprovalEffect effect = describe("installSkill", "{\"source\":\"" + "s".repeat(1000) + "\"}");

        assertTrue(effect.summary().length() < 140, effect.summary());
    }

    @Test
    void anotherToolIsNotDescribed() throws Exception {
        assertEquals(Optional.empty(), SkillHubSummaries.TABLE.describe("searchSkillHub", JSON.readTree("{}")));
    }

    @Test
    void aPortugueseConversationReadsTheCardInPortuguese() throws Exception {
        assertPortuguese("installSkill", "{\"source\":\"acme/notes\"}",
                new ApprovalEffect("Aprovar a instalação de uma skill?",
                        "Instalar a skill \"acme/notes\"", "Instalar", "Não instalar"));
        assertPortuguese("installSkillFromText", "{}",
                new ApprovalEffect("Aprovar a instalação de uma skill?",
                        "Instalar uma skill a partir de um texto colado", "Instalar", "Não instalar"));
        assertPortuguese("installSkillsFromSource", "{\"skills\":\"notes,plans\",\"source\":\"acme/all\"}",
                new ApprovalEffect("Aprovar a instalação de skills?",
                        "Instalar as skills \"notes,plans\" de \"acme/all\"", "Instalar", "Não instalar"));
        assertPortuguese("updateSkill", "{\"name\":\"notes\"}",
                new ApprovalEffect("Aprovar a atualização de uma skill?",
                        "Atualizar a skill \"notes\" a partir da origem", "Atualizar", "Não atualizar"));
        assertPortuguese("publishSkill", "{\"name\":\"notes\"}",
                new ApprovalEffect("Aprovar a publicação de uma skill?",
                        "Publicar a skill \"notes\" no hub", "Publicar", "Não publicar"));
    }

    private static void assertPortuguese(String tool, String arguments, ApprovalEffect expected) throws Exception {
        assertEquals(expected, SkillHubSummaries.TABLE.describe(tool, JSON.readTree(arguments), "pt").orElseThrow());
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return SkillHubSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
