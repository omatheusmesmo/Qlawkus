package dev.omatheusmesmo.qlawkus.tools.google.drive;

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
class GoogleDriveUploadClientRetryTest {

    WireMock wiremock;

    @Inject
    @RestClient
    GoogleDriveUploadClient client;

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
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/upload/drive/v3/files?uploadType=multipart&fields=id"))
                .inScenario("retry")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(WireMock.aResponse().withStatus(503))
                .willSetStateTo("second attempt"));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/upload/drive/v3/files?uploadType=multipart&fields=id"))
                .inScenario("retry")
                .whenScenarioStateIs("second attempt")
                .willReturn(WireMock.aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"file-1\",\"name\":\"report.pdf\"}")));

        client.upload("multipart", "id", "multipart/related; boundary=b", "content".getBytes());

        wiremock.verifyThat(2, WireMock.postRequestedFor(
                WireMock.urlEqualTo("/upload/drive/v3/files?uploadType=multipart&fields=id")));
    }

    @Test
    void aPermanentFailureIsNotRetried() {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/upload/drive/v3/files?uploadType=multipart&fields=id"))
                .willReturn(WireMock.aResponse().withStatus(401)));

        assertThrows(ClientWebApplicationException.class,
                () -> client.upload("multipart", "id", "multipart/related; boundary=b", "content".getBytes()));

        wiremock.verifyThat(1, WireMock.postRequestedFor(
                WireMock.urlEqualTo("/upload/drive/v3/files?uploadType=multipart&fields=id")));
    }
}
