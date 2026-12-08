package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.secrets.KeystoreSecretWriter;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

/** Without the database vault the credential goes to the encrypted secrets keystore. */
@QuarkusTest
@ConnectWireMock
class GoogleCredentialPersistenceTest {

    private static final String ALIAS = "qlawkus.google-credential";

    WireMock wiremock;

    @Inject
    CredentialVaultService vault;

    @Inject
    KeystoreSecretWriter keystore;

    @Inject
    Event<RefreshTokenCapturedEvent> captured;

    @BeforeEach
    void authorize() {
        wiremock.resetToDefaultMappings();
        captured.fireAsync(new RefreshTokenCapturedEvent("first-refresh", "openid email"))
                .toCompletableFuture().join();
    }

    @Test
    void theRefreshTokenIsStoredAndTheAccessTokenIsNot() {
        answerTokenRequests(200, "{\"access_token\":\"short-lived\",\"expires_in\":3600}");
        vault.forceRenewAccessToken();

        String stored = keystore.readSecret(ALIAS).orElseThrow();
        assertTrue(stored.contains("first-refresh"));
        assertTrue(stored.contains("openid email"));
        assertFalse(stored.contains("short-lived"));
    }

    @Test
    void aRotatedRefreshTokenReplacesTheStoredOne() {
        answerTokenRequests(200,
                "{\"access_token\":\"short-lived\",\"expires_in\":3600,\"refresh_token\":\"rotated-refresh\"}");
        vault.forceRenewAccessToken();

        assertTrue(keystore.readSecret(ALIAS).orElseThrow().contains("rotated-refresh"));
    }

    @Test
    void aRefusedRefreshTokenStaysRefusedAfterARestart() {
        answerTokenRequests(400, "{\"error\":\"invalid_grant\"}");
        vault.forceRenewAccessToken();

        assertTrue(keystore.readSecret(ALIAS).orElseThrow().contains("\"reauthorizationRequired\":true"));
    }

    private void answerTokenRequests(int status, String body) {
        wiremock.register(WireMock.post(WireMock.urlPathEqualTo("/token"))
                .willReturn(WireMock.aResponse().withStatus(status)
                        .withHeader("Content-Type", "application/json")
                        .withBody(body)));
    }
}
