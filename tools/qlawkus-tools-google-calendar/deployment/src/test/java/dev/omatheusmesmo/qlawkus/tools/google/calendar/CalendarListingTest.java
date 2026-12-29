package dev.omatheusmesmo.qlawkus.tools.google.calendar;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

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
 * A weekly series expands into many instances, so one page rarely covers a month. The listing follows
 * {@code nextPageToken} up to a hard cap, and past the cap it says where the listing stopped instead of
 * letting the agent read a cut-off page as the whole range.
 */
@QuarkusTest
@ConnectWireMock
class CalendarListingTest {

    private static final String EVENTS_PATH = "/calendar/v3/calendars/primary/events";

    private static final DateTimeFormatter WEEKDAY_DATE = DateTimeFormatter.ofPattern("EEE yyyy-MM-dd", Locale.ENGLISH);

    private static final int PAGE_SIZE = 25;

    private static final int CAP = 250;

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
    }

    @Test
    void listEventsFollowsTheNextPageTokenToTheSecondPage() {
        stubList(null,
                page("page-2", item("e1", "Standup", timed("2026-12-01T09:00:00-03:00"), timed("2026-12-01T09:30:00-03:00"))));
        stubList("page-2", page(null, item("e2", "Holiday", allDay("2026-12-04"), allDay("2026-12-05"))));

        String result = calendarTool.listEvents(30);

        assertTrue(result.contains("Standup") && result.contains("Holiday"), "Got: " + result);
        assertFalse(result.contains("More events after"), "The range was complete. Got: " + result);
        wiremock.verifyThat(2, getRequestedFor(urlPathEqualTo(EVENTS_PATH)));
    }

    @Test
    void listEventsStopsAtTheCapAndSaysWhereTheListingEnds() {
        LocalDate first = LocalDate.of(2026, 1, 1);
        for (int page = 0; page < CAP / PAGE_SIZE; page++) {
            String[] items = new String[PAGE_SIZE];
            for (int i = 0; i < PAGE_SIZE; i++) {
                int index = page * PAGE_SIZE + i;
                String day = first.plusDays(index).toString();
                items[i] = item("e" + index, "Event " + index, allDay(day), allDay(first.plusDays(index + 1).toString()));
            }
            stubList(page == 0 ? null : "page-" + page, page("page-" + (page + 1), items));
        }

        String result = calendarTool.listEvents(400);

        LocalDate last = first.plusDays(CAP - 1);
        assertTrue(result.contains("Event 249 | Start:"), "The 250th instance must be listed. Got: " + result);
        assertFalse(result.contains("Event 250"), "Nothing past the cap may be listed. Got: " + result);
        assertTrue(result.startsWith("More events after " + last.format(WEEKDAY_DATE) + ": narrow the range.\n<external-data "),
                "The notice is the tool's, so it stays outside the block. Got: " + result);
        wiremock.verifyThat(CAP / PAGE_SIZE, getRequestedFor(urlPathEqualTo(EVENTS_PATH)));
    }

    @Test
    void listEventsDoesNotWarnWhenTheTokenRunsOutBeforeTheCap() {
        stubList(null,
                page("page-2", item("e1", "Only", timed("2026-12-01T09:00:00-03:00"), timed("2026-12-01T09:30:00-03:00"))));
        stubList("page-2",
                page(null, item("e2", "Later", timed("2026-12-03T09:00:00-03:00"), timed("2026-12-03T09:30:00-03:00"))));

        String result = calendarTool.listEvents(7);

        assertFalse(result.contains("More events after"), "Got: " + result);
    }

    @Test
    void listEventsNamesTheWeekdayOfATimedEvent() {
        stubList(null, page(null, item("e1", "Call", timed("2026-12-01T15:00:00-03:00"), timed("2026-12-01T15:30:00-03:00"))));

        String result = calendarTool.listEvents(7);

        assertTrue(result.contains("Start: Tue 2026-12-01 15:00"), "Got: " + result);
        assertTrue(result.contains("End: Tue 2026-12-01 15:30"), "Got: " + result);
    }

    @Test
    void listEventsNamesTheWeekdayOfAnAllDayEventWithItsInclusiveEnd() {
        stubList(null, page(null, item("e1", "Holiday", allDay("2026-12-04"), allDay("2026-12-05"))));

        String result = calendarTool.listEvents(7);

        assertTrue(result.contains("Start: Fri 2026-12-04 (all day)"), "Got: " + result);
        assertTrue(result.contains("End: Sat 2026-12-05 (all day)"), "Got: " + result);
    }

    @Test
    void listEventsShowsAnotherZonesEventInTheConfiguredZoneWithItsWeekday() {
        stubList(null, page(null, item("e1", "New York Call",
                timed("2026-12-01T23:30:00-05:00", "America/New_York"),
                timed("2026-12-02T00:00:00-05:00", "America/New_York"))));

        String result = calendarTool.listEvents(7);

        assertTrue(result.contains("Start: Wed 2026-12-02 01:30"),
                "The event is 01:30 on the 2nd in the configured zone. Got: " + result);
        assertTrue(result.contains("End: Wed 2026-12-02 02:00"), "Got: " + result);
        assertFalse(result.contains("Tue 2026-12-01"), "Got: " + result);
    }

    private void stubList(String requestedToken, String body) {
        wiremock.register(WireMock.get(urlPathEqualTo(EVENTS_PATH))
                .withQueryParam("pageToken", requestedToken == null ? absent() : equalTo(requestedToken))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(body)));
    }

    private static String page(String nextToken, String... items) {
        String token = nextToken == null ? "" : ",\"nextPageToken\":\"" + nextToken + "\"";
        return "{\"items\":[" + String.join(",", items) + "]" + token + "}";
    }

    private static String item(String id, String summary, String start, String end) {
        return "{\"id\":\"" + id + "\",\"summary\":\"" + summary + "\",\"start\":" + start + ",\"end\":" + end + "}";
    }

    private static String timed(String dateTime) {
        return "{\"dateTime\":\"" + dateTime + "\"}";
    }

    private static String timed(String dateTime, String zone) {
        return "{\"dateTime\":\"" + dateTime + "\",\"timeZone\":\"" + zone + "\"}";
    }

    private static String allDay(String date) {
        return "{\"date\":\"" + date + "\"}";
    }
}
