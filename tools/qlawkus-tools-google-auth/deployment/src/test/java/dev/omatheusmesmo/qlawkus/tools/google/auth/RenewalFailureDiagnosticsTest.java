package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/**
 * A stored credential that Google refuses to renew is not authorized in practice, so the startup report
 * must say so (renew=failed) instead of reporting authorized=yes, and a later successful renewal clears it.
 */
@QuarkusTest
@ConnectWireMock
@TestProfile(VaultRenewalProfile.class)
class RenewalFailureDiagnosticsTest {

    private static final String PASSPHRASE = "passphrase-renewal";
    private static final String REFUSED = "{\"error\":\"invalid_grant\"}";
    private static final String GRANTED = "{\"access_token\":\"tok\",\"token_type\":\"Bearer\",\"expires_in\":3600}";

    WireMock wiremock;

    @Inject
    CredentialVaultService vault;

    @Inject
    GoogleDiagnostics diagnostics;

    @BeforeEach
    @Transactional
    void storeCredentialEncryptedUnderTheProfilePassphrase() {
        wiremock.resetToDefaultMappings();
        GoogleCredential.deleteAll();
        AesEncryptor encryptor = new AesEncryptor(PASSPHRASE);

        GoogleCredential credential = new GoogleCredential();
        credential.provider = "google";
        credential.encryptedRefreshToken = encryptor.encrypt("refresh-token-value");
        credential.tokenType = "Bearer";
        credential.persist();
    }

    @Test
    void aRefusedRenewalIsReportedAsAStoredCredentialThatCannotBeRenewed() {
        tokenEndpointReplies(400, REFUSED);

        vault.forceRenewAccessToken();

        assertTrue(vault.renewalFailing());
        DiagnosticLine line = diagnostics.lines().get(0);
        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("datasource=on vault=db authorized=no renew=invalid_grant", line.summary());
        assertTrue(line.action().contains("startGoogleAuthorization"), line.action());
    }

    @Test
    void aStoredCredentialTheVaultPassphraseCannotDecryptIsDegradedNotAuthorized() {
        QuarkusTransaction.requiringNew().run(
                () -> GoogleCredential.findByProvider("google").encryptedRefreshToken = new AesEncryptor("another-passphrase")
                        .encrypt("refresh-token-value"));

        DiagnosticLine line = diagnostics.lines().get(0);

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("datasource=on vault=db authorized=no decrypt=failed", line.summary());
        assertTrue(line.action().contains("startGoogleAuthorization"), line.action());
    }

    @Test
    void aSuccessfulRenewalClearsTheFailure() {
        tokenEndpointReplies(400, REFUSED);
        vault.forceRenewAccessToken();

        tokenEndpointReplies(200, GRANTED);
        vault.forceRenewAccessToken();

        assertFalse(vault.renewalFailing());
        assertEquals(DiagnosticLine.Severity.OK, diagnostics.lines().get(0).severity());
    }

    private void tokenEndpointReplies(int status, String body) {
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token"))
                .willReturn(WireMock.aResponse().withStatus(status)
                        .withHeader("Content-Type", "application/json")
                        .withBody(body)));
    }
}
