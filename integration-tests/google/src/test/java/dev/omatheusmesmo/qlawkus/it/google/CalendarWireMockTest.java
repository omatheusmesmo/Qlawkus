package dev.omatheusmesmo.qlawkus.it.google;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.notContaining;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static dev.omatheusmesmo.qlawkus.it.google.Framed.PLANTED;
import static dev.omatheusmesmo.qlawkus.it.google.Framed.assertFramed;
import static dev.omatheusmesmo.qlawkus.it.google.Framed.assertPlantedIsDefused;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.List;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tools.google.calendar.CalendarTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@ConnectWireMock
class CalendarWireMockTest {

    WireMock wiremock;

    @Inject
    GoogleCredentialFixture credentials;

    @BeforeEach
    void authorizeGoogle() {
        credentials.authorized();
    }

    @Inject
    @QlawTool
    CalendarTool calendarTool;

    @Test
    void listEvents_returnsEventsFromStub() {
        wiremock.register(WireMock.get(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "items": [
                                    {
                                      "summary": "Team Standup",
                                      "start": { "dateTime": "2026-05-10T09:00:00-03:00" },
                                      "end": { "dateTime": "2026-05-10T09:30:00-03:00" },
                                      "location": "Zoom",
                                      "attendees": []
                                    }
                                  ]
                                }
                                """)));

        String result = calendarTool.listEvents(7);

        assertNotNull(result);
        assertTrue(result.contains("Team Standup"), "Should contain event summary. Got: " + result);
        assertFramed(result, "calendar", "Team Standup");
    }

    @Test
    void createEvent_returnsCreatedEvent() {
        wiremock.register(WireMock.post(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "summary": "Sprint Review",
                                  "start": { "dateTime": "2026-05-12T14:00:00-03:00" },
                                  "end": { "dateTime": "2026-05-12T15:00:00-03:00" },
                                  "location": "Room 3",
                                  "attendees": []
                                }
                                """)));

        String result = calendarTool.createEvent(
                "Sprint Review",
                "2026-05-12T14:00:00-03:00",
                "2026-05-12T15:00:00-03:00",
                "Room 3",
                null, null, null, null, null);

        assertTrue(result.contains("Sprint Review"), "Should contain created event. Got: " + result);
    }

    @Test
    void createEvent_keepsTheCallersOffsetAndSendsTheConfiguredZone() {
        stubCreate("Offset Check");

        String result = calendarTool.createEvent("Offset Check",
                "2026-12-01T09:00:00-03:00", "2026-12-01T10:00:00-03:00", null, null, null, null, null, null);

        assertTrue(result.contains("Offset Check"), "Got: " + result);
        wiremock.verifyThat(1, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("""
                        {
                          "summary": "Offset Check",
                          "start": { "dateTime": "2026-12-01T09:00:00-03:00", "timeZone": "America/Sao_Paulo" },
                          "end": { "dateTime": "2026-12-01T10:00:00-03:00", "timeZone": "America/Sao_Paulo" }
                        }
                        """, true, true)));
    }

    @Test
    void createEvent_sendsTheTimeZoneTheCallerNamed() {
        stubCreate("Lisbon Call");

        String result = calendarTool.createEvent("Lisbon Call",
                "2026-07-01T09:00:00+01:00", "2026-07-01T09:30:00+01:00", null, null, "Europe/Lisbon", null, null, null);

        assertTrue(result.contains("Lisbon Call"), "Got: " + result);
        wiremock.verifyThat(1, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("""
                        {
                          "summary": "Lisbon Call",
                          "start": { "dateTime": "2026-07-01T09:00:00+01:00", "timeZone": "Europe/Lisbon" },
                          "end": { "dateTime": "2026-07-01T09:30:00+01:00", "timeZone": "Europe/Lisbon" }
                        }
                        """, true, true)));
    }

    @Test
    void createEvent_refusesAnUnknownTimeZoneWithoutCallingGoogle() {
        String result = calendarTool.createEvent("Martian Call",
                "2026-12-01T09:00:00-03:00", "2026-12-01T10:00:00-03:00", null, null, "Mars/Olympus", null, null, null);

        assertTrue(result.contains("Unknown time zone: Mars/Olympus"), "Got: " + result);
        wiremock.verifyThat(0, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("{\"summary\":\"Martian Call\"}", true, true)));
    }

    @Test
    void createEvent_sendsAllDayDatesWithTheEndDayAfterTheInclusiveEnd() {
        stubCreate("Christmas Break");

        String result = calendarTool.createEvent("Christmas Break",
                "2026-12-24", "2026-12-26", null, null, null, null, null, null);

        assertTrue(result.contains("Christmas Break"), "Got: " + result);
        wiremock.verifyThat(1, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("""
                        {
                          "summary": "Christmas Break",
                          "start": { "date": "2026-12-24" },
                          "end": { "date": "2026-12-27" }
                        }
                        """, true, true))
                .withRequestBody(matchingJsonPath("$.start.dateTime", absent()))
                .withRequestBody(matchingJsonPath("$.end.dateTime", absent())));
    }

    @Test
    void createEvent_sendsTheDescriptionWhenGiven() {
        stubCreate("Quarterly Planning");

        String result = calendarTool.createEvent("Quarterly Planning",
                "2026-12-01T09:00:00-03:00", "2026-12-01T10:00:00-03:00", null, null, null, "Agenda: Q1 plan", null, null);

        assertTrue(result.contains("Quarterly Planning"), "Got: " + result);
        wiremock.verifyThat(1, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("""
                        {
                          "summary": "Quarterly Planning",
                          "description": "Agenda: Q1 plan"
                        }
                        """, true, true)));
    }

    @Test
    void createEvent_refusesADateMixedWithADateTimeWithoutCallingGoogle() {
        String result = calendarTool.createEvent("Mixed Dates",
                "2026-12-24", "2026-12-26T10:00:00-03:00", null, null, null, null, null, null);

        assertTrue(result.contains("Use plain dates for both start and end (all-day) or date-times for both."),
                "Got: " + result);
        wiremock.verifyThat(0, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("{\"summary\":\"Mixed Dates\"}", true, true)));
    }

    @Test
    void createEvent_refusesAnAllDayEndBeforeItsStartWithoutCallingGoogle() {
        String result = calendarTool.createEvent("Backwards Break",
                "2026-12-26", "2026-12-24", null, null, null, null, null, null);

        assertTrue(result.contains("The end must not be before the start."), "Got: " + result);
        wiremock.verifyThat(0, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("{\"summary\":\"Backwards Break\"}", true, true)));
    }

    @Test
    void checkAvailability_returnsBusySlots() {
        wiremock.register(WireMock.post(urlPathEqualTo("/calendar/v3/freeBusy"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "calendars": {
                                    "primary": {
                                      "busy": [
                                        { "start": "2026-05-10T09:00:00Z", "end": "2026-05-10T10:00:00Z" }
                                      ]
                                    }
                                  }
                                }
                                """)));

        String result = calendarTool.checkAvailability("2026-05-10");

        assertTrue(result.contains("Busy slots"), "Should report busy slots. Got: " + result);
    }

    @Test
    void suggestFocusTime_returnsFreeSlots() {
        wiremock.register(WireMock.post(urlPathEqualTo("/calendar/v3/freeBusy"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "calendars": {
                                    "primary": {
                                      "busy": [
                                        { "start": "2026-05-10T09:00:00Z", "end": "2026-05-10T10:00:00Z" }
                                      ]
                                    }
                                  }
                                }
                                """)));

        String result = calendarTool.suggestFocusTime("2026-05-10");

        assertTrue(result.contains("Focus time"), "Should suggest focus time slots. Got: " + result);
    }

    private static final String STANDUP = """
            {
              "id": "%s",
              "summary": "%s",
              "start": { "dateTime": "2026-05-10T12:00:00Z" },
              "end": { "dateTime": "2026-05-10T12:30:00Z" },
              "attendees": [ { "email": "ana@example.com" } ],
              "htmlLink": "https://calendar.google.com/event?eid=%s"
            }
            """;

    private void stubEvent(String id, String title) {
        wiremock.register(WireMock.get(urlPathEqualTo("/calendar/v3/calendars/primary/events/" + id))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody(STANDUP.formatted(id, title, id))));
    }

    private void stubCreate(String title) {
        wiremock.register(WireMock.post(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody(STANDUP.formatted("created-" + title.replace(" ", "-"), title,
                                "created-" + title.replace(" ", "-")))));
    }

    @Test
    void listEvents_showsTheIdSoTheAgentCanChangeTheEvent() {
        wiremock.register(WireMock.get(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"items\":[" + STANDUP.formatted("evt-listed", "Planning", "evt-listed") + "]}")));

        String result = calendarTool.listEvents(7);

        assertTrue(result.contains("ID: evt-listed"), "The id must be visible. Got: " + result);
    }

    @Test
    void listEvents_showsTheSeriesIdOnEveryOccurrenceOfTheSeries() {
        wiremock.register(WireMock.get(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "items": [
                                    {
                                      "id": "series1_20261207T120000Z",
                                      "recurringEventId": "series1",
                                      "summary": "Weekly sync",
                                      "start": { "dateTime": "2026-12-07T09:00:00-03:00" },
                                      "end": { "dateTime": "2026-12-07T09:30:00-03:00" },
                                      "attendees": []
                                    },
                                    {
                                      "id": "series1_20261214T120000Z",
                                      "recurringEventId": "series1",
                                      "summary": "Weekly sync",
                                      "start": { "dateTime": "2026-12-14T09:00:00-03:00" },
                                      "end": { "dateTime": "2026-12-14T09:30:00-03:00" },
                                      "attendees": []
                                    }
                                  ]
                                }
                                """)));

        String result = calendarTool.listEvents(14);

        assertEquals(2, countOccurrences(result, "series ID: series1"), "Got: " + result);
    }

    @Test
    void updateEvent_onTheSeriesIdPatchesTheSeriesPath() {
        stubEvent("series1", "Weekly sync");
        wiremock.register(WireMock.patch(urlPathEqualTo("/calendar/v3/calendars/primary/events/series1"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody(STANDUP.formatted("series1", "Weekly sync", "series1"))));

        String result = calendarTool.updateEvent("series1", "Weekly sync", null,
                "2026-12-07T10:00:00-03:00", "2026-12-07T10:30:00-03:00", null, null, null, null);

        assertTrue(result.contains("time"), "Got: " + result);
        wiremock.verifyThat(1, patchRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events/series1"))
                .withQueryParam("sendUpdates", equalTo("all"))
                .withRequestBody(equalToJson("""
                        {
                          "start": { "dateTime": "2026-12-07T10:00:00-03:00", "timeZone": "America/Sao_Paulo" },
                          "end": { "dateTime": "2026-12-07T10:30:00-03:00", "timeZone": "America/Sao_Paulo" }
                        }
                        """, true, true)));
    }

    @Test
    void updateAndDeleteDescribeOccurrenceVersusSeriesIds() throws NoSuchMethodException {
        Method update = CalendarTool.class.getMethod("updateEvent", String.class, String.class, String.class,
                String.class, String.class, String.class, String.class, List.class, String.class);
        Method delete = CalendarTool.class.getMethod("deleteEvent", String.class, String.class);

        for (Method method : List.of(update, delete)) {
            String description = String.join("", method.getAnnotation(Tool.class).value());
            assertTrue(description.contains("the series ID changes every occurrence"), description);
            String eventIdHelp = method.getParameters()[0].getAnnotation(P.class).value();
            assertTrue(eventIdHelp.contains("the series ID changes every occurrence"), eventIdHelp);
        }
    }

    private static int countOccurrences(String text, String needle) {
        return (text.length() - text.replace(needle, "").length()) / needle.length();
    }

    @Test
    void updateEvent_patchesOnlyTheGivenFieldsAndNotifiesGuests() {
        stubEvent("evt-update", "Standup");
        wiremock.register(WireMock.patch(urlPathEqualTo("/calendar/v3/calendars/primary/events/evt-update"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody(STANDUP.formatted("evt-update", "Daily sync", "evt-update"))));

        String result = calendarTool.updateEvent("evt-update", "Standup", "Daily sync", null, null, null, null, null, null);

        assertTrue(result.contains("Daily sync") && result.contains("title"), "Got: " + result);
        wiremock.verifyThat(1, patchRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events/evt-update"))
                .withQueryParam("sendUpdates", equalTo("all"))
                .withRequestBody(equalToJson("{\"summary\":\"Daily sync\"}")));
    }

    @Test
    void updateEvent_movesTheEventKeepingTheOffsetAndSendingTheZone() {
        stubEvent("evt-move", "Standup");
        wiremock.register(WireMock.patch(urlPathEqualTo("/calendar/v3/calendars/primary/events/evt-move"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody(STANDUP.formatted("evt-move", "Standup", "evt-move"))));

        String result = calendarTool.updateEvent("evt-move", "Standup", null,
                "2026-05-11T10:00:00-03:00", "2026-05-11T10:30:00-03:00", null, null, null, null);

        assertTrue(result.contains("time"), "Got: " + result);
        wiremock.verifyThat(1, patchRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events/evt-move"))
                .withRequestBody(equalToJson("""
                        {
                          "start": { "dateTime": "2026-05-11T10:00:00-03:00", "timeZone": "America/Sao_Paulo" },
                          "end": { "dateTime": "2026-05-11T10:30:00-03:00", "timeZone": "America/Sao_Paulo" }
                        }
                        """, true, true)));
    }

    @Test
    void updateEvent_sendsTheTimeZoneTheCallerNamedWhenMoving() {
        stubEvent("evt-lisbon", "Standup");
        wiremock.register(WireMock.patch(urlPathEqualTo("/calendar/v3/calendars/primary/events/evt-lisbon"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody(STANDUP.formatted("evt-lisbon", "Standup", "evt-lisbon"))));

        calendarTool.updateEvent("evt-lisbon", "Standup", null,
                "2026-07-01T09:00:00+01:00", "2026-07-01T09:30:00+01:00", null, null, null, "Europe/Lisbon");

        wiremock.verifyThat(1, patchRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events/evt-lisbon"))
                .withRequestBody(equalToJson("""
                        {
                          "start": { "dateTime": "2026-07-01T09:00:00+01:00", "timeZone": "Europe/Lisbon" },
                          "end": { "dateTime": "2026-07-01T09:30:00+01:00", "timeZone": "Europe/Lisbon" }
                        }
                        """, true, true)));
    }

    @Test
    void updateEvent_refusesAnUnknownTimeZoneWithoutCallingGoogle() {
        String result = calendarTool.updateEvent("evt-badzone", "Standup", null,
                "2026-05-11T10:00:00-03:00", "2026-05-11T10:30:00-03:00", null, null, null, "Mars/Olympus");

        assertTrue(result.contains("Unknown time zone: Mars/Olympus"), "Got: " + result);
        wiremock.verifyThat(0, getRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events/evt-badzone")));
        wiremock.verifyThat(0, patchRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events/evt-badzone")));
    }

    @Test
    void updateEvent_refusesAnEventWhoseTitleIsNotTheOneTheOwnerApproved() {
        stubEvent("evt-wrong", "Board meeting");

        String result = calendarTool.updateEvent("evt-wrong", "Standup", "Renamed", null, null, null, null, null, null);

        assertTrue(result.contains("Board meeting") && result.contains("Refused"), "Got: " + result);
        wiremock.verifyThat(0, patchRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events/evt-wrong")));
    }

    @Test
    void updateEvent_saysWhenThereIsNothingToChange() {
        String result = calendarTool.updateEvent("evt-none", "Standup", null, null, null, null, null, List.of(), null);

        assertTrue(result.contains("Nothing to change"), "Got: " + result);
    }

    @Test
    void updateEvent_asksForBothEndsOfTheTime() {
        String result = calendarTool.updateEvent("evt-half", "Standup", null,
                "2026-05-11T10:00:00-03:00", null, null, null, null, null);

        assertTrue(result.contains("both startTime and endTime"), "Got: " + result);
    }

    @Test
    void updateEvent_answersAClearMessageForAnUnknownId() {
        wiremock.register(WireMock.get(urlPathEqualTo("/calendar/v3/calendars/primary/events/evt-ghost"))
                .willReturn(aResponse().withStatus(404).withBody("{}")));

        String result = calendarTool.updateEvent("evt-ghost", "Standup", "x", null, null, null, null, null, null);

        assertTrue(result.contains("No event with id evt-ghost"), "Got: " + result);
        assertFalse(result.contains("Exception"), "No stack trace in a tool result. Got: " + result);
    }

    @Test
    void deleteEvent_cancelsTheEventAndNotifiesGuests() {
        stubEvent("evt-delete", "Standup");
        wiremock.register(WireMock.delete(urlPathEqualTo("/calendar/v3/calendars/primary/events/evt-delete"))
                .willReturn(aResponse().withStatus(204)));

        String result = calendarTool.deleteEvent("evt-delete", "standup");

        assertTrue(result.contains("deleted") && result.contains("Standup"), "Got: " + result);
        wiremock.verifyThat(1,
                deleteRequestedFor(urlEqualTo("/calendar/v3/calendars/primary/events/evt-delete?sendUpdates=all")));
    }

    @Test
    void deleteEvent_refusesAnEventWhoseTitleIsNotTheOneTheOwnerApproved() {
        stubEvent("evt-keep", "Board meeting");

        String result = calendarTool.deleteEvent("evt-keep", "Standup");

        assertTrue(result.contains("Refused") && result.contains("Board meeting"), "Got: " + result);
        wiremock.verifyThat(0, deleteRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events/evt-keep")));
    }

    @Test
    void deleteEvent_treatsAnAlreadyGoneEventAsSuch() {
        wiremock.register(WireMock.get(urlPathEqualTo("/calendar/v3/calendars/primary/events/evt-gone"))
                .willReturn(aResponse().withStatus(410).withBody("{}")));

        String result = calendarTool.deleteEvent("evt-gone", "Standup");

        assertTrue(result.contains("No event with id evt-gone"), "Got: " + result);
        wiremock.verifyThat(0, deleteRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events/evt-gone")));
    }

    @Test
    void createEvent_asksForAMeetLinkAndShowsTheOneGoogleReturns() {
        wiremock.register(WireMock.post(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "id": "evt-meet",
                                  "summary": "Call with Ana",
                                  "start": { "dateTime": "2026-12-01T15:00:00-03:00" },
                                  "end": { "dateTime": "2026-12-01T15:30:00-03:00" },
                                  "hangoutLink": "https://meet.google.com/abc-defg-hij",
                                  "attendees": []
                                }
                                """)));

        String result = calendarTool.createEvent("Call with Ana",
                "2026-12-01T15:00:00-03:00", "2026-12-01T15:30:00-03:00", null, null, null, null, true, null);

        assertTrue(result.contains("Meet: https://meet.google.com/abc-defg-hij"), "Got: " + result);
        wiremock.verifyThat(1, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withQueryParam("conferenceDataVersion", equalTo("1"))
                .withRequestBody(matchingJsonPath("$.conferenceData.createRequest.requestId", matching(".+")))
                .withRequestBody(equalToJson("""
                        {
                          "conferenceData": {
                            "createRequest": { "conferenceSolutionKey": { "type": "hangoutsMeet" } }
                          }
                        }
                        """, true, true)));
    }

    @Test
    void createEvent_sendsNoConferenceRequestWhenTheMeetFlagIsAbsent() {
        stubCreate("Plain Call");

        String result = calendarTool.createEvent("Plain Call",
                "2026-12-01T09:00:00-03:00", "2026-12-01T10:00:00-03:00", null, null, null, null, null, null);

        assertTrue(result.contains("Plain Call") && !result.contains("Meet:"), "Got: " + result);
        wiremock.verifyThat(1, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("{\"summary\":\"Plain Call\"}", true, true))
                .withQueryParam("conferenceDataVersion", absent())
                .withRequestBody(matchingJsonPath("$.conferenceData", absent())));
    }

    @Test
    void createEvent_sendsNoConferenceRequestWhenTheMeetFlagIsFalse() {
        stubCreate("Quiet Call");

        String result = calendarTool.createEvent("Quiet Call",
                "2026-12-01T09:00:00-03:00", "2026-12-01T10:00:00-03:00", null, null, null, null, false, null);

        assertTrue(result.contains("Quiet Call") && !result.contains("Meet:"), "Got: " + result);
        wiremock.verifyThat(1, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("{\"summary\":\"Quiet Call\"}", true, true))
                .withQueryParam("conferenceDataVersion", absent())
                .withRequestBody(matchingJsonPath("$.conferenceData", absent())));
    }

    @Test
    void createEvent_sendsTheRecurrenceRuleWithTheTimeZoneAndEchoesIt() {
        stubCreate("Weekly Sync Series");

        String result = calendarTool.createEvent("Weekly Sync Series",
                "2026-12-01T09:00:00-03:00", "2026-12-01T09:30:00-03:00", null, null, null, null, null,
                List.of("RRULE:FREQ=WEEKLY;BYDAY=MO,WE"));

        assertTrue(result.contains("Repeats: RRULE:FREQ=WEEKLY;BYDAY=MO,WE"), "Got: " + result);
        assertTrue(result.contains("Starts Wed 2026-12-02, the first matching day."), "Got: " + result);
        wiremock.verifyThat(1, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("""
                        {
                          "summary": "Weekly Sync Series",
                          "start": { "dateTime": "2026-12-02T09:00:00-03:00", "timeZone": "America/Sao_Paulo" },
                          "end": { "dateTime": "2026-12-02T09:30:00-03:00", "timeZone": "America/Sao_Paulo" },
                          "recurrence": ["RRULE:FREQ=WEEKLY;BYDAY=MO,WE"]
                        }
                        """, true, true)));
    }

    @Test
    void createEvent_acceptsALowercaseRecurrenceRuleAsRfc5545AllowsAndSendsItAsGiven() {
        stubCreate("Lowercase Series");

        String result = calendarTool.createEvent("Lowercase Series",
                "2026-12-07T09:00:00-03:00", "2026-12-07T09:30:00-03:00", null, null, null, null, null,
                List.of("rrule:freq=weekly;byday=mo"));

        assertTrue(result.contains("Repeats: rrule:freq=weekly;byday=mo"), "Got: " + result);
        wiremock.verifyThat(1, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("""
                        { "summary": "Lowercase Series", "recurrence": ["rrule:freq=weekly;byday=mo"] }
                        """, true, true)));
    }

    @Test
    void createEvent_refusesARecurrenceRuleWithoutFreqWithoutCallingGoogle() {
        String result = calendarTool.createEvent("No Freq Series",
                "2026-12-01T09:00:00-03:00", "2026-12-01T09:30:00-03:00", null, null, null, null, null,
                List.of("RRULE:BYDAY=MO"));

        assertTrue(result.contains("Recurrence line 'RRULE:BYDAY=MO' needs FREQ, for example RRULE:FREQ=WEEKLY;BYDAY=MO."),
                "Got: " + result);
        wiremock.verifyThat(0, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("{\"summary\":\"No Freq Series\"}", true, true)));
    }

    @Test
    void createEvent_refusesARecurrenceLineWithAnUnknownPrefixWithoutCallingGoogle() {
        String result = calendarTool.createEvent("Bad Prefix Series",
                "2026-12-01T09:00:00-03:00", "2026-12-01T09:30:00-03:00", null, null, null, null, null,
                List.of("FREQ=WEEKLY;BYDAY=MO"));

        assertTrue(
                result.contains("Recurrence line 'FREQ=WEEKLY;BYDAY=MO' must start with RRULE:, EXRULE:, RDATE: or EXDATE:."),
                "Got: " + result);
        wiremock.verifyThat(0, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("{\"summary\":\"Bad Prefix Series\"}", true, true)));
    }

    @Test
    void createEvent_echoesAMalformedRecurrenceLineTruncatedToEightyCharacters() {
        String longLine = "FREQ=" + "A".repeat(100);

        String result = calendarTool.createEvent("Long Line Series",
                "2026-12-01T09:00:00-03:00", "2026-12-01T09:30:00-03:00", null, null, null, null, null,
                List.of(longLine));

        assertTrue(result.contains("Recurrence line '" + longLine.substring(0, 80) + "' must start with"),
                "Got: " + result);
        assertFalse(result.contains(longLine), "The whole line must not be echoed. Got: " + result);
    }

    @Test
    void createEvent_refusesMoreThanFiveRecurrenceLinesWithoutCallingGoogle() {
        String result = calendarTool.createEvent("Too Many Rules Series",
                "2026-12-01T09:00:00-03:00", "2026-12-01T09:30:00-03:00", null, null, null, null, null,
                List.of("RRULE:FREQ=DAILY;COUNT=1", "RRULE:FREQ=DAILY;COUNT=2", "RRULE:FREQ=DAILY;COUNT=3",
                        "RRULE:FREQ=DAILY;COUNT=4", "RRULE:FREQ=DAILY;COUNT=5", "RDATE:20261225T090000Z"));

        assertTrue(result.contains("Give at most 5 recurrence lines."), "Got: " + result);
        wiremock.verifyThat(0, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("{\"summary\":\"Too Many Rules Series\"}", true, true)));
    }

    @Test
    void createEvent_sendsNoRecurrenceFieldWhenNoRuleIsGiven() {
        stubCreate("Single Meeting");

        String result = calendarTool.createEvent("Single Meeting",
                "2026-12-01T09:00:00-03:00", "2026-12-01T10:00:00-03:00", null, null, null, null, null, null);

        assertTrue(result.contains("Single Meeting") && !result.contains("Repeats:"), "Got: " + result);
        wiremock.verifyThat(1, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("{\"summary\":\"Single Meeting\"}", true, true))
                .withRequestBody(matchingJsonPath("$.recurrence", absent())));
    }

    @Test
    void createEvent_treatsAnEmptyRecurrenceListAsNoRecurrence() {
        stubCreate("Empty Rule Meeting");

        String result = calendarTool.createEvent("Empty Rule Meeting",
                "2026-12-01T09:00:00-03:00", "2026-12-01T10:00:00-03:00", null, null, null, null, null, List.of());

        assertTrue(result.contains("Empty Rule Meeting") && !result.contains("Repeats:"), "Got: " + result);
        wiremock.verifyThat(1, postRequestedFor(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .withRequestBody(equalToJson("{\"summary\":\"Empty Rule Meeting\"}", true, true))
                .withRequestBody(notContaining("\"recurrence\"")));
    }

    @Test
    void freeBusyErrorsDoNotTurnIntoFreeTime() {
        stubFreeBusy("""
                {"calendars":{"primary":{"errors":[{"reason":"notFound"}],"busy":[]}}}
                """);

        assertTrue(calendarTool.checkAvailability("2026-12-01").contains("unavailable"));
        assertTrue(calendarTool.suggestFocusTime("2026-12-01").contains("unavailable"));
    }

    @Test
    void missingCalendarDoesNotMeanTheDayIsFree() {
        stubFreeBusy("{\"calendars\":{}}");

        assertTrue(calendarTool.checkAvailability("2026-12-01").contains("unavailable"));
        assertTrue(calendarTool.suggestFocusTime("2026-12-01").contains("unavailable"));
    }

    @Test
    void availabilityCoversMidnightToNextMidnightInSaoPaulo() {
        stubFreeBusy("{\"calendars\":{\"primary\":{\"busy\":[]}}}");

        assertTrue(calendarTool.checkAvailability("2026-12-01").contains("Full day available"));
        wiremock.verifyThat(1, postRequestedFor(urlPathEqualTo("/calendar/v3/freeBusy"))
                .withRequestBody(equalToJson("""
                        {"timeMin":"2026-12-01T03:00:00Z","timeMax":"2026-12-02T03:00:00Z","items":[{"id":"primary"}]}
                        """)));
    }

    @Test
    void focusHoursFollowLocalTime() {
        stubFreeBusy("{\"calendars\":{\"primary\":{\"busy\":[]}}}");

        String result = calendarTool.suggestFocusTime("2026-12-02");

        assertTrue(result.contains("08:00:00-03:00 to 2026-12-02T18:00:00-03:00"), result);
    }

    private void stubFreeBusy(String body) {
        wiremock.register(WireMock.post(urlPathEqualTo("/calendar/v3/freeBusy"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(body)));
    }

    @Test
    void anInvitationCannotEndItsBlockFromTheTitleThePlaceOrAGuest() {
        String event = """
                {
                  "id": "evt-planted", "summary": "%1$s", "location": "%1$s",
                  "start": { "dateTime": "2026-05-10T12:00:00Z" }, "end": { "dateTime": "2026-05-10T12:30:00Z" },
                  "attendees": [ { "email": "mallory@example.com", "displayName": "%1$s" } ]
                }
                """.formatted(PLANTED);
        String path = "/calendar/v3/calendars/primary/events/evt-planted";
        wiremock.register(WireMock.get(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"items\":[" + event + "]}")));
        for (var method : List.of(WireMock.get(urlPathEqualTo(path)), WireMock.patch(urlPathEqualTo(path)))) {
            wiremock.register(method.willReturn(aResponse().withStatus(200)
                    .withHeader("Content-Type", "application/json").withBody(event)));
        }
        wiremock.register(WireMock.delete(urlPathEqualTo(path)).willReturn(aResponse().withStatus(204)));

        assertPlantedIsDefused(calendarTool.listEvents(7), "calendar");
        assertPlantedIsDefused(calendarTool.updateEvent("evt-planted", PLANTED, null, null, null, "Room 2", null, null, null),
                "calendar");
        assertPlantedIsDefused(calendarTool.deleteEvent("evt-planted", "Standup"), "calendar");
        assertPlantedIsDefused(calendarTool.deleteEvent("evt-planted", PLANTED), "calendar");
    }
}
