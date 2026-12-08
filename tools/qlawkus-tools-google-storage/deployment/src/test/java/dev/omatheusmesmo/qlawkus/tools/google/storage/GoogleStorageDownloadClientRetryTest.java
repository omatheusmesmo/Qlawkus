package dev.omatheusmesmo.qlawkus.tools.google.storage;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

import jakarta.inject.Inject;

import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.jboss.resteasy.reactive.ClientWebApplicationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;

import dev.omatheusmesmo.qlawkus.tools.google.auth.CredentialVaultService;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Transient failures (429, 5xx, network) are retried with backoff; permanent failures (401, 404, ...)
 * are not, since retrying those cannot succeed and only delays surfacing the real problem.
 */
@QuarkusTest
@ConnectWireMock
class GoogleStorageDownloadClientRetryTest {

    WireMock wiremock;

    @Inject
    @RestClient
    GoogleStorageDownloadClient client;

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
    void aTransientFailureIsRetriedUntilSuccess() {
        wiremock.register(WireMock.get(WireMock.urlEqualTo("/storage/v1/b/my-bucket/o/my-object?alt=media"))
                .inScenario("retry")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(WireMock.aResponse().withStatus(503))
                .willSetStateTo("second attempt"));
        wiremock.register(WireMock.get(WireMock.urlEqualTo("/storage/v1/b/my-bucket/o/my-object?alt=media"))
                .inScenario("retry")
                .whenScenarioStateIs("second attempt")
                .willReturn(WireMock.aResponse().withStatus(200)
                        .withHeader("Content-Type", "text/plain")
                        .withBody("file contents")));

        client.downloadObject("my-bucket", "my-object", "media");

        wiremock.verifyThat(2, WireMock.getRequestedFor(WireMock.urlEqualTo("/storage/v1/b/my-bucket/o/my-object?alt=media")));
    }

    @Test
    void aPermanentFailureIsNotRetried() {
        wiremock.register(WireMock.get(WireMock.urlEqualTo("/storage/v1/b/my-bucket/o/my-object?alt=media"))
                .willReturn(WireMock.aResponse().withStatus(401)));

        assertThrows(ClientWebApplicationException.class,
                () -> client.downloadObject("my-bucket", "my-object", "media"));

        wiremock.verifyThat(1, WireMock.getRequestedFor(WireMock.urlEqualTo("/storage/v1/b/my-bucket/o/my-object?alt=media")));
    }
}
