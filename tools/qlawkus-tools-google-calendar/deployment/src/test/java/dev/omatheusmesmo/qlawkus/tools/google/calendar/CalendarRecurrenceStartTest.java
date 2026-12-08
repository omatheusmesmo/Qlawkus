package dev.omatheusmesmo.qlawkus.tools.google.calendar;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.util.List;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tools.google.auth.CredentialVaultService;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Per RFC 5545 the start of a series is always its first instance, so a start that the rule excludes
 * would put an occurrence on a day the owner did not ask for. The start moves to the first matching day
 * and the reply says so; rules the shift cannot judge are sent unchanged.
 */
@QuarkusTest
@ConnectWireMock
class CalendarRecurrenceStartTest {

    private static final String EVENTS_PATH = "/calendar/v3/calendars/primary/events";

    private static final String SHIFT_NOTE = "Starts Wed 2026-12-02, the first matching day.";

    WireMock wiremock;

    @Inject
    @QlawTool
    CalendarTool calendarTool;

    @InjectMock
    CredentialVaultService vault;

    @BeforeEach
    void resetWiremock() {
        when(vault.hasCredential()).thenReturn(true);
        when(vault.getAccessToken()).thenReturn("test-access-token");
        wiremock.resetToDefaultMappings();
        wiremock.resetScenarios();
        wiremock.register(WireMock.post(urlPathEqualTo(EVENTS_PATH))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"created\",\"summary\":\"Series\","
                                + "\"start\":{\"dateTime\":\"2026-12-02T09:00:00-03:00\"},"
                                + "\"end\":{\"dateTime\":\"2026-12-02T09:30:00-03:00\"}}")));
    }

    @Test
    void aTuesdayStartWithMondayAndWednesdayMovesToWednesdayKeepingTheDuration() {
        String result = calendarTool.createEvent("Mon and Wed Sync",
                "2026-12-01T09:00:00-03:00", "2026-12-01T10:30:00-03:00", null, null, null, null, null,
                List.of("RRULE:FREQ=WEEKLY;BYDAY=MO,WE"));

        assertTrue(result.contains(SHIFT_NOTE), "Got: " + result);
        verifyPosted("""
                {
                  "summary": "Mon and Wed Sync",
                  "start": { "dateTime": "2026-12-02T09:00:00-03:00", "timeZone": "America/Sao_Paulo" },
                  "end": { "dateTime": "2026-12-02T10:30:00-03:00", "timeZone": "America/Sao_Paulo" },
                  "recurrence": ["RRULE:FREQ=WEEKLY;BYDAY=MO,WE"]
                }
                """);
    }

    @Test
    void anAllDayStartMovesAndKeepsItsInclusiveSpan() {
        String result = calendarTool.createEvent("Retreat",
                "2026-12-01", "2026-12-02", null, null, null, null, null,
                List.of("RRULE:FREQ=WEEKLY;BYDAY=MO,WE"));

        assertTrue(result.contains(SHIFT_NOTE), "Got: " + result);
        verifyPosted("""
                {
                  "summary": "Retreat",
                  "start": { "date": "2026-12-02" },
                  "end": { "date": "2026-12-04" },
                  "recurrence": ["RRULE:FREQ=WEEKLY;BYDAY=MO,WE"]
                }
                """);
    }

    @Test
    void aLowercaseRuleShiftsTheStartAndIsSentAsGiven() {
        String result = calendarTool.createEvent("Lowercase Series",
                "2026-12-01T09:00:00-03:00", "2026-12-01T09:30:00-03:00", null, null, null, null, null,
                List.of("rrule:freq=weekly;byday=we,fr"));

        assertTrue(result.contains(SHIFT_NOTE), "Got: " + result);
        verifyPosted("""
                {
                  "start": { "dateTime": "2026-12-02T09:00:00-03:00" },
                  "recurrence": ["rrule:freq=weekly;byday=we,fr"]
                }
                """);
    }

    @Test
    void aPlainDayAmongOrdinalDaysIsTheDayTheStartMovesTo() {
        String result = calendarTool.createEvent("Monthly Series",
                "2026-12-01T09:00:00-03:00", "2026-12-01T09:30:00-03:00", null, null, null, null, null,
                List.of("RRULE:FREQ=MONTHLY;BYDAY=1MO,WE"));

        assertTrue(result.contains(SHIFT_NOTE), "Got: " + result);
        verifyPosted("""
                {
                  "start": { "dateTime": "2026-12-02T09:00:00-03:00" },
                  "recurrence": ["RRULE:FREQ=MONTHLY;BYDAY=1MO,WE"]
                }
                """);
    }

    @Test
    void aStartThatAlreadyMatchesIsKept() {
        String result = calendarTool.createEvent("Tue Thu Series",
                "2026-12-01T09:00:00-03:00", "2026-12-01T09:30:00-03:00", null, null, null, null, null,
                List.of("RRULE:FREQ=WEEKLY;BYDAY=TU,TH"));

        assertFalse(result.contains("Starts"), "Got: " + result);
        verifyPosted("""
                {
                  "start": { "dateTime": "2026-12-01T09:00:00-03:00" },
                  "recurrence": ["RRULE:FREQ=WEEKLY;BYDAY=TU,TH"]
                }
                """);
    }

    @Test
    void aRuleWithoutByDayKeepsTheStart() {
        String result = calendarTool.createEvent("Plain Weekly",
                "2026-12-01T09:00:00-03:00", "2026-12-01T09:30:00-03:00", null, null, null, null, null,
                List.of("RRULE:FREQ=WEEKLY"));

        assertFalse(result.contains("Starts"), "Got: " + result);
        verifyPosted("""
                {
                  "start": { "dateTime": "2026-12-01T09:00:00-03:00" },
                  "recurrence": ["RRULE:FREQ=WEEKLY"]
                }
                """);
    }

    @Test
    void aRuleWithByMonthDayKeepsTheStart() {
        String result = calendarTool.createEvent("Payday",
                "2026-12-01T09:00:00-03:00", "2026-12-01T09:30:00-03:00", null, null, null, null, null,
                List.of("RRULE:FREQ=MONTHLY;BYMONTHDAY=15;BYDAY=MO"));

        assertFalse(result.contains("Starts"), "Got: " + result);
        verifyPosted("""
                {
                  "start": { "dateTime": "2026-12-01T09:00:00-03:00" },
                  "recurrence": ["RRULE:FREQ=MONTHLY;BYMONTHDAY=15;BYDAY=MO"]
                }
                """);
    }

    @Test
    void aRuleWithBySetPosKeepsTheStart() {
        String result = calendarTool.createEvent("Last Weekday",
                "2026-12-01T09:00:00-03:00", "2026-12-01T09:30:00-03:00", null, null, null, null, null,
                List.of("RRULE:FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1"));

        assertFalse(result.contains("Starts"), "Got: " + result);
        verifyPosted("""
                {
                  "start": { "dateTime": "2026-12-01T09:00:00-03:00" },
                  "recurrence": ["RRULE:FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1"]
                }
                """);
    }

    @Test
    void aRuleWhoseOnlyByDayIsOrdinalKeepsTheStart() {
        String result = calendarTool.createEvent("Last Friday",
                "2026-12-01T09:00:00-03:00", "2026-12-01T09:30:00-03:00", null, null, null, null, null,
                List.of("RRULE:FREQ=MONTHLY;BYDAY=-1FR"));

        assertFalse(result.contains("Starts"), "Got: " + result);
        verifyPosted("""
                {
                  "start": { "dateTime": "2026-12-01T09:00:00-03:00" },
                  "recurrence": ["RRULE:FREQ=MONTHLY;BYDAY=-1FR"]
                }
                """);
    }

    private void verifyPosted(String json) {
        wiremock.verifyThat(1, postRequestedFor(urlPathEqualTo(EVENTS_PATH))
                .withRequestBody(equalToJson(json, true, true)));
    }
}
