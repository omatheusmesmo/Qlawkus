package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;

/**
 * Every failed Google authorization says the cause and the action, whichever path it came from, and never
 * logs the provider's free-text description or a code it cannot vouch for.
 */
class GoogleOAuthLogTest {

    private static final String PROVIDER_TEXT = "s3cr3t-text";

    @Test
    void aDeclinedConsentLogsTheCodeAndItsActionButNeverTheProviderDescription() {
        GoogleAuthorizationService service = service(null, null);

        List<String> lines = warnings(() -> service.complete(null, null, "access_denied", PROVIDER_TEXT, "callback"));

        assertEquals(List.of("GoogleAuthorization: via=callback code=missing state=unchecked outcome=GOOGLE_ERROR. "
                + "error=access_denied. The owner declined the consent screen; start authorization again."), lines);
        assertNoPlantedText(lines, PROVIDER_TEXT);
    }

    @Test
    void anUnsafeErrorCodeIsLoggedAsUnknownNeverAsRawText() {
        GoogleAuthorizationService service = service(null, null);

        List<String> lines = warnings(() -> service.complete(null, null, "ya29 raw token", PROVIDER_TEXT, "chat"));

        assertEquals(List.of("GoogleAuthorization: via=chat code=missing state=unchecked outcome=GOOGLE_ERROR. "
                + "error=unknown."), lines);
        assertNoPlantedText(lines, "ya29");
        assertNoPlantedText(lines, PROVIDER_TEXT);
    }

    @Test
    void aRejectedCodeExchangeLogsTheProviderCodeButNeverItsDescription() {
        GoogleOAuthStateStore stateStore = mock(GoogleOAuthStateStore.class);
        when(stateStore.consume("state-1")).thenReturn(new GoogleOAuthState());
        GoogleDeviceFlowClient oauthClient = mock(GoogleDeviceFlowClient.class);
        when(oauthClient.exchangeAuthorizationCode(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TokenResponse(null, null, null, 0, "invalid_grant", PROVIDER_TEXT));
        GoogleAuthorizationService service = service(oauthClient, stateStore);

        List<String> lines = errors(() -> service.complete("code-1", "state-1", null, null, "callback"));

        assertEquals(1, lines.size(), () -> "expected one error line, got " + lines);
        assertTrue(lines.get(0).startsWith("GoogleAuthorization: token exchange rejected error=invalid_grant."),
                lines.get(0));
        assertTrue(lines.get(0).contains("The authorization code expired or was already used"), lines.get(0));
        assertFalse(lines.get(0).contains("refresh token"), lines.get(0));
        assertNoPlantedText(lines, PROVIDER_TEXT);
        assertNoPlantedText(lines, "code-1");
    }

    @Test
    void aSpentStateLogsTheActionToStartAgain() {
        GoogleOAuthStateStore stateStore = mock(GoogleOAuthStateStore.class);
        when(stateStore.consume("state-1")).thenReturn(null);
        GoogleAuthorizationService service = service(null, stateStore);

        List<String> lines = warnings(() -> service.complete("code-1", "state-1", null, null, "console"));

        assertEquals(List.of("GoogleAuthorization: via=console code=present state=invalid outcome=INVALID_STATE. "
                + "Start the authorization again."), lines);
    }

    @Test
    void aMissingOauthClientLogsTheActionToConfigureOne() {
        GoogleAuthorizationUrls authorizationUrls = mock(GoogleAuthorizationUrls.class);
        when(authorizationUrls.clientConfigured()).thenReturn(false);
        GoogleOAuthStartResource resource = new GoogleOAuthStartResource(authorizationUrls);

        List<String> lines = warnings(resource::start);

        assertEquals(List.of("GoogleOAuthStart: authorization requested but no OAuth client is configured. "
                + "Set GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET, then restart."), lines);
    }

    private static GoogleAuthorizationService service(GoogleDeviceFlowClient oauthClient, GoogleOAuthStateStore stateStore) {
        return new GoogleAuthorizationService(mock(GoogleAuthConfig.class), oauthClient, stateStore, null, null, null, null,
                null);
    }

    private static void assertNoPlantedText(List<String> lines, String planted) {
        assertFalse(lines.stream().anyMatch(line -> line.contains(planted)), () -> "leaked " + planted + " in " + lines);
    }

    private static List<String> warnings(Runnable action) {
        return captured(action, Level.WARNING);
    }

    private static List<String> errors(Runnable action) {
        return captured(action, Level.SEVERE);
    }

    private static List<String> captured(Runnable action, Level level) {
        List<String> messages = new CopyOnWriteArrayList<>();
        Logger root = Logger.getLogger("");
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                String message = record.getMessage();
                if (record.getLevel().intValue() == level.intValue() && message != null
                        && (message.startsWith("GoogleOAuth") || message.startsWith("GoogleAuthorization"))) {
                    messages.add(message);
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        root.addHandler(handler);
        try {
            action.run();
        } finally {
            root.removeHandler(handler);
        }
        return List.copyOf(messages);
    }
}
