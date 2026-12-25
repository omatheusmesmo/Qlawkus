package dev.omatheusmesmo.qlawkus.tools.google.calendar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;

class CalendarApprovalSummaryTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void deletingAnEventNamesItsTitleAndOffersDeleteOrKeep() throws Exception {
        ApprovalEffect effect = describe("deleteEvent",
                "{\"currentTitle\":\"Call teste Meet\",\"eventId\":\"4opf18n0m0ru7g8sqfrh1b1ugk\"}");

        assertEquals("Approve deleting an event?", effect.title());
        assertEquals("Delete the event \"Call teste Meet\"", effect.summary());
        assertEquals("Delete", effect.approveLabel());
        assertEquals("Keep", effect.denyLabel());
        assertFalse(effect.summary().contains("4opf18n0m0ru7g8sqfrh1b1ugk"));
    }

    @Test
    void updatingAnEventNamesItAndItsNewTime() throws Exception {
        ApprovalEffect effect = describe("updateEvent",
                "{\"currentTitle\":\"Standup\",\"eventId\":\"e1\",\"startTime\":\"2026-12-02T10:00:00-03:00\","
                        + "\"description\":\"SECRET-notes\"}");

        assertEquals("Approve changing an event?", effect.title());
        assertEquals("Change the event \"Standup\" (new start 2026-12-02T10:00:00-03:00)", effect.summary());
        assertEquals("Change", effect.approveLabel());
        assertFalse(effect.summary().contains("SECRET"));
    }

    @Test
    void creatingAnEventNamesItsTitleAndStart() throws Exception {
        ApprovalEffect effect = describe("createEvent",
                "{\"summary\":\"Lunch\",\"startTime\":\"2026-12-02T12:00:00-03:00\",\"endTime\":\"x\","
                        + "\"description\":\"SECRET-notes\"}");

        assertEquals("Approve creating an event?", effect.title());
        assertEquals("Create the event \"Lunch\" starting 2026-12-02T12:00:00-03:00", effect.summary());
        assertEquals("Create", effect.approveLabel());
        assertEquals("Don't create", effect.denyLabel());
        assertFalse(effect.summary().contains("SECRET"));
    }

    @Test
    void aLongTitleIsCutSoTheSentenceStaysShort() throws Exception {
        ApprovalEffect effect = describe("deleteEvent", "{\"currentTitle\":\"" + "t".repeat(1000) + "\"}");

        assertTrue(effect.summary().length() < 120, effect.summary());
        assertTrue(effect.summary().contains("..."));
    }

    @Test
    void aMissingTitleStillReadsAsASentence() throws Exception {
        assertEquals("Delete an event", describe("deleteEvent", "{\"eventId\":\"e1\"}").summary());
    }

    @Test
    void anotherToolIsNotDescribed() throws Exception {
        assertEquals(Optional.empty(), CalendarSummaries.TABLE.describe("listEvents", JSON.readTree("{}")));
    }

    @Test
    void aPortugueseConversationReadsTheCardInPortuguese() throws Exception {
        assertPortuguese("deleteEvent", "{\"currentTitle\":\"Example meeting\"}",
                new ApprovalEffect("Aprovar a exclusão de um evento?",
                        "Excluir o evento \"Example meeting\"", "Excluir", "Manter"));
        assertPortuguese("updateEvent", "{\"currentTitle\":\"Example meeting\",\"startTime\":\"2026-11-20T10:00\"}",
                new ApprovalEffect("Aprovar a mudança de um evento?",
                        "Mudar o evento \"Example meeting\" (novo início 2026-11-20T10:00)", "Mudar", "Não mudar"));
        assertPortuguese("createEvent", "{\"summary\":\"Example meeting\",\"startTime\":\"2026-11-20T10:00\"}",
                new ApprovalEffect("Aprovar a criação de um evento?",
                        "Criar o evento \"Example meeting\" com início em 2026-11-20T10:00", "Criar", "Não criar"));
    }

    private static void assertPortuguese(String tool, String arguments, ApprovalEffect expected) throws Exception {
        assertEquals(expected, CalendarSummaries.TABLE.describe(tool, JSON.readTree(arguments), "pt").orElseThrow());
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return CalendarSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
