package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

@QuarkusTest
@ConnectWireMock
@TestProfile(StoredCredentialProfile.class)
class GoogleCredentialRestartTest {

    WireMock wiremock;

    @Inject
    CredentialVaultService vault;

    @Test
    void aStoredCredentialIsUsedAfterARestartWithoutAuthorizingAgain() {
        wiremock.register(WireMock.post(WireMock.urlPathEqualTo("/token"))
                .willReturn(WireMock.aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"access_token\":\"fresh-access\",\"expires_in\":3600,\"token_type\":\"Bearer\"}")));

        assertTrue(vault.connected(), "known from the boot, before any call to Google");
        assertTrue(vault.hasUsableRefreshToken());
        assertEquals(Optional.of(StoredCredentialProfile.SCOPES), vault.grantedScopes());
        assertEquals("fresh-access", vault.getAccessToken());
        wiremock.verifyThat(WireMock.postRequestedFor(WireMock.urlPathEqualTo("/token"))
                .withRequestBody(containing("refresh_token=" + StoredCredentialProfile.REFRESH_TOKEN)));
    }
}
