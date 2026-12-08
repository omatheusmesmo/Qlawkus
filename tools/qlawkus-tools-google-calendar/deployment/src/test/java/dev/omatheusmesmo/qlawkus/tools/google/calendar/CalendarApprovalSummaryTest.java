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

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return CalendarSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
