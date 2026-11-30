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

class GoogleOAuthLogTest {

    private static final String PROVIDER_TEXT = "s3cr3t-text";

    @Test
    void aDeclinedConsentLogsTheCodeAndItsActionButNeverTheProviderDescription() {
        GoogleOAuthCallbackResource resource = new GoogleOAuthCallbackResource();

        List<String> lines = warnings(() -> resource.callback(null, null, "access_denied", PROVIDER_TEXT));

        assertEquals(List.of("GoogleOAuth callback: Google returned error=access_denied. "
                + "The owner declined the consent screen; start authorization again."), lines);
        assertNoPlantedText(lines, PROVIDER_TEXT);
    }

    @Test
    void anUnsafeErrorCodeIsLoggedAsUnknownNeverAsRawText() {
        GoogleOAuthCallbackResource resource = new GoogleOAuthCallbackResource();

        List<String> lines = warnings(() -> resource.callback(null, null, "ya29 raw token", PROVIDER_TEXT));

        assertEquals(List.of("GoogleOAuth callback: Google returned error=unknown."), lines);
        assertNoPlantedText(lines, "ya29");
        assertNoPlantedText(lines, PROVIDER_TEXT);
    }

    @Test
    void aRejectedCodeExchangeLogsTheProviderCodeButNeverItsDescription() {
        GoogleOAuthCallbackResource resource = new GoogleOAuthCallbackResource();
        resource.config = mock(GoogleAuthConfig.class);
        resource.stateStore = mock(GoogleOAuthStateStore.class);
        when(resource.stateStore.consume("state-1")).thenReturn(new GoogleOAuthState());
        resource.oauthClient = mock(GoogleDeviceFlowClient.class);
        when(resource.oauthClient.exchangeAuthorizationCode(any(), any(), any(), any(), any()))
                .thenReturn(new TokenResponse(null, null, null, 0, "invalid_grant", PROVIDER_TEXT));

        List<String> lines = errors(() -> resource.callback("code-1", "state-1", null, null));

        assertEquals(1, lines.size(), () -> "expected one error line, got " + lines);
        assertTrue(lines.get(0).startsWith("GoogleOAuth callback: token exchange rejected error=invalid_grant."),
                lines.get(0));
        assertTrue(lines.get(0).contains("The authorization code expired or was already used"), lines.get(0));
        assertFalse(lines.get(0).contains("refresh token"), lines.get(0));
        assertNoPlantedText(lines, PROVIDER_TEXT);
    }

    @Test
    void aMissingStateLogsTheActionToStartAgain() {
        GoogleOAuthCallbackResource resource = new GoogleOAuthCallbackResource();
        resource.stateStore = mock(GoogleOAuthStateStore.class);
        when(resource.stateStore.consume("state-1")).thenReturn(null);

        List<String> lines = warnings(() -> resource.callback("code-1", "state-1", null, null));

        assertEquals(List.of("GoogleOAuth callback: state token invalid or expired. Start the authorization again."),
                lines);
    }

    @Test
    void aMissingOauthClientLogsTheActionToConfigureOne() {
        GoogleOAuthStartResource resource = new GoogleOAuthStartResource();
        resource.authorizationUrls = mock(GoogleAuthorizationUrls.class);
        when(resource.authorizationUrls.clientConfigured()).thenReturn(false);

        List<String> lines = warnings(resource::start);

        assertEquals(List.of("GoogleOAuthStart: authorization requested but no OAuth client is configured. "
                + "Set GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET, then restart."), lines);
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
                if (record.getLevel().intValue() == level.intValue()
                        && record.getMessage() != null && record.getMessage().startsWith("GoogleOAuth")) {
                    messages.add(record.getMessage());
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
