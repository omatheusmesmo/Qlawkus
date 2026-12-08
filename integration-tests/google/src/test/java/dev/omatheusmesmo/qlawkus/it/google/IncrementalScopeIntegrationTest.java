package dev.omatheusmesmo.qlawkus.it.google;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tools.google.auth.CredentialVaultService;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleAuthorizationService;
import dev.omatheusmesmo.qlawkus.tools.google.calendar.CalendarTool;
import dev.omatheusmesmo.qlawkus.tools.google.gmail.GmailTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Verifies that an {@code insufficient_scope} 403 response from Google produces an error naming
 * the needed scope and an incremental consent link with {@code include_granted_scopes=true} and PKCE,
 * and that completing the incremental flow merges the new scope with previously granted scopes.
 */
@QuarkusTest
@ConnectWireMock
class IncrementalScopeIntegrationTest {

    private static final Pattern CONSENT_URL = Pattern.compile("https://accounts\\.google\\.com/o/oauth2/v2/auth\\S+");

    WireMock wiremock;

    @Inject
    GoogleCredentialFixture credentials;

    @Inject
    CredentialVaultService vault;

    @Inject
    GoogleAuthorizationService authorizationService;

    @Inject
    @QlawTool
    GmailTool gmailTool;

    @Inject
    @QlawTool
    CalendarTool calendarTool;

    @BeforeEach
    void setup() {
        wiremock.resetToDefaultMappings();
        wiremock.resetRequests();
        credentials.authorized();
        wiremock.register(WireMock.post(urlPathEqualTo("/token"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(
                                "{\"access_token\":\"refreshed-token\",\"refresh_token\":\"merged-rt\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
    }

    @Test
    void gmailListInsufficientScopeReturnsNeededScopeAndIncrementalConsentLink() {
        wiremock.register(WireMock.get(urlPathEqualTo("/gmail/v1/users/me/messages"))
                .willReturn(aResponse()
                        .withStatus(403)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "error": {
                                    "code": 403,
                                    "message": "Request had insufficient authentication scopes.",
                                    "details": [{ "reason": "ACCESS_TOKEN_SCOPE_INSUFFICIENT" }],
                                    "status": "PERMISSION_DENIED"
                                  }
                                }
                                """)));

        String result = gmailTool.listEmails(null, null);

        assertTrue(result.contains("insufficient scope"), result);
        assertTrue(result.contains("https://www.googleapis.com/auth/gmail.readonly"), result);
        assertTrue(result.contains("include_granted_scopes=true"), result);
        assertTrue(result.contains("code_challenge_method=S256"), result);
    }

    @Test
    void calendarInsufficientScopeCompletesIncrementalAuthAndMergesScopes() throws InterruptedException {
        vault.persistRefreshToken("initial-rt", "openid email profile https://www.googleapis.com/auth/gmail.readonly");
        wiremock.register(WireMock.get(urlPathEqualTo("/calendar/v3/calendars/primary/events"))
                .willReturn(aResponse()
                        .withStatus(403)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "error": {
                                    "code": 403,
                                    "message": "Request had insufficient authentication scopes.",
                                    "errors": [{ "reason": "insufficientPermissions" }],
                                    "status": "PERMISSION_DENIED"
                                  }
                                }
                                """)));

        String result = calendarTool.listEvents(7);

        assertTrue(result.contains("https://www.googleapis.com/auth/calendar"), result);
        Matcher matcher = CONSENT_URL.matcher(result);
        assertTrue(matcher.find(), result);
        String url = matcher.group();
        assertEquals("true", queryParam(url, "include_granted_scopes"));
        assertEquals("consent", queryParam(url, "prompt"));

        String state = queryParam(url, "state");
        GoogleAuthorizationService.Outcome outcome = authorizationService.completeFromAddress(
                "http://localhost:8742/api/google/oauth/callback?state=" + state + "&code=inc-code", "console");
        assertTrue(outcome.authorized(), outcome.message());

        String granted = awaitScopesContaining(
                "https://www.googleapis.com/auth/gmail.readonly",
                "https://www.googleapis.com/auth/calendar");
        Set<String> scopeSet = Arrays.stream(granted.split("\\s+")).collect(Collectors.toSet());
        assertTrue(scopeSet.contains("https://www.googleapis.com/auth/gmail.readonly"), granted);
        assertTrue(scopeSet.contains("https://www.googleapis.com/auth/calendar"), granted);
    }

    private String awaitScopesContaining(String... expected) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        String last = "";
        while (System.nanoTime() < deadline) {
            Optional<String> scopes = vault.grantedScopes();
            if (scopes.isPresent()) {
                last = scopes.get();
                Set<String> set = Arrays.stream(last.split("\\s+")).collect(Collectors.toSet());
                if (Arrays.stream(expected).allMatch(set::contains)) {
                    return last;
                }
            }
            Thread.sleep(50);
        }
        return last;
    }

    private static String queryParam(String url, String name) {
        for (String pair : URI.create(url).getRawQuery().split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8).equals(name)) {
                return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return "";
    }
}
