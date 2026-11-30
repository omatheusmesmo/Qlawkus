package dev.omatheusmesmo.qlawkus.it.google;

import com.github.tomakehurst.wiremock.client.WireMock;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tools.google.calendar.CalendarTool;
import dev.omatheusmesmo.qlawkus.tools.google.gmail.GmailTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
@ConnectWireMock
class GoogleNotConnectedTest {

    private static final String NOT_CONNECTED =
        "Google is not connected. Ask the owner to authorize it with startGoogleAuthorization, then retry.";

    private static final String CALENDAR_EVENTS = "/calendar/v3/calendars/primary/events";

    WireMock wiremock;

    @Inject
    @QlawTool
    CalendarTool calendarTool;

    @Inject
    @QlawTool
    GmailTool gmailTool;

    @Inject
    GoogleCredentialFixture credentials;

    @BeforeEach
    void clearRecordedRequests() {
        wiremock.resetRequests();
    }

    @Test
    void listEvents_withoutCredential_returnsNotConnectedAndSendsNoRequest() {
        credentials.notAuthorized();

        String result = calendarTool.listEvents(7);

        assertEquals(NOT_CONNECTED, result);
        wiremock.verifyThat(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void listEmails_withoutCredential_returnsNotConnectedAndSendsNoRequest() {
        credentials.notAuthorized();

        String result = gmailTool.listEmails(null, null);

        assertEquals(NOT_CONNECTED, result);
        wiremock.verifyThat(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void listEvents_refreshTokenGoogleRefuses_sendsNoUnauthenticatedRequest() {
        credentials.refreshTokenOnly();
        stubTokenRefresh("{\"error\": \"invalid_grant\"}");

        String result = calendarTool.listEvents(7);

        assertTrue(result.contains("access token is missing or expired"), "Got: " + result);
        wiremock.verifyThat(0, anyRequestedFor(urlPathMatching("/calendar/.*")));
    }

    @Test
    void listEvents_403WithInsufficientPermissionsReportsInsufficientScope() {
        credentials.authorized();
        stubTokenRefresh("{\"access_token\": \"refreshed-token\", \"token_type\": \"Bearer\", \"expires_in\": 3600}");
        stubCalendarForbidden("""
                {
                  "error": {
                    "code": 403,
                    "message": "Request had insufficient authentication scopes.",
                    "errors": [{ "reason": "insufficientPermissions" }],
                    "status": "PERMISSION_DENIED"
                  }
                }
                """);

        String result = calendarTool.listEvents(7);

        assertTrue(result.contains("insufficient scope"), "Got: " + result);
        assertFalse(result.contains(NOT_CONNECTED), "Got: " + result);
    }

    @Test
    void listEvents_403WithoutScopeCodeDoesNotReportInsufficientScope() {
        credentials.authorized();
        stubTokenRefresh("{\"access_token\": \"refreshed-token\", \"token_type\": \"Bearer\", \"expires_in\": 3600}");
        stubCalendarForbidden("""
                {
                  "error": {
                    "code": 403,
                    "message": "Forbidden",
                    "errors": [{ "reason": "forbidden" }],
                    "status": "PERMISSION_DENIED"
                  }
                }
                """);

        String result = calendarTool.listEvents(7);

        assertTrue(result.contains("HTTP 403"), "Got: " + result);
        assertFalse(result.contains("insufficient"), "Got: " + result);
    }

    private void stubTokenRefresh(String body) {
        wiremock.register(WireMock.post(urlPathEqualTo("/token"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(body)));
    }

    private void stubCalendarForbidden(String body) {
        wiremock.register(WireMock.get(urlPathEqualTo(CALENDAR_EVENTS))
                .willReturn(aResponse()
                        .withStatus(403)
                        .withHeader("Content-Type", "application/json")
                        .withBody(body)));
    }
}
