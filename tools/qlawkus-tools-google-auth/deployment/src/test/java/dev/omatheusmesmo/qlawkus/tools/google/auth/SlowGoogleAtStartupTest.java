package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;

import jakarta.inject.Inject;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.ops.StartupWork;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.test.junit.QuarkusMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/** A slow or absent network must not hold the start, which renews an expired Google token in the database vault. */
@QuarkusTest
@ConnectWireMock
@TestProfile(VaultRenewalProfile.class)
class SlowGoogleAtStartupTest {

    WireMock wiremock;

    @Inject
    CredentialVaultService vault;

    @BeforeEach
    void storeACredentialWithoutAnAccessToken() {
        wiremock.resetToDefaultMappings();
        QuarkusTransaction.requiringNew().run(() -> GoogleCredential.deleteAll());
        vault.persistRefreshToken("refresh-token", "openid");
    }

    @Test
    void theStartDoesNotWaitForTheTokenEndpointAndTheTokenIsStillRenewed() {
        tokenEndpointAnswersAfter(3_000);

        vault.onStartup(new StartupEvent());

        assertNull(storedAccessToken(), "the start waited for the token endpoint");
        Awaitility.await().until(() -> storedAccessToken() != null);
    }

    @Test
    void aStopEndsTheRenewalWithoutReportingAFailure() {
        tokenEndpointAnswersAfter(30_000);
        StartupWork stopped = new StartupWork();
        QuarkusMock.installMockForType(stopped, StartupWork.class);
        try (CapturedLogs logs = new CapturedLogs()) {
            vault.onStartup(new StartupEvent());
            Awaitility.await().until(() -> logs.text().contains("renewing now"));

            stopped.stop(Duration.ofSeconds(10));

            assertTrue(logs.text().contains("renewal interrupted by the shutdown"), logs.text());
            assertFalse(logs.text().contains("Failed to renew"), logs.text());
            assertFalse(vault.renewalFailing());
            assertNull(storedAccessToken());
        }
    }

    private void tokenEndpointAnswersAfter(int milliseconds) {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token"))
                .willReturn(WireMock.okJson("{\"access_token\":\"tok\",\"token_type\":\"Bearer\",\"expires_in\":3600}")
                        .withFixedDelay(milliseconds)));
    }

    private static String storedAccessToken() {
        return QuarkusTransaction.requiringNew().call(() -> GoogleCredential.findByProvider("google").encryptedAccessToken);
    }
}
