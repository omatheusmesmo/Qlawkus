package dev.omatheusmesmo.qlawkus.tools.google.sheets;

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
class GoogleSheetsRestClientRetryTest {

    WireMock wiremock;

    @Inject
    @RestClient
    GoogleSheetsRestClient client;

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
        wiremock.register(WireMock.get(WireMock.urlEqualTo("/v4/spreadsheets/sheet-1/values/A1:B2"))
                .inScenario("retry")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(WireMock.aResponse().withStatus(503))
                .willSetStateTo("second attempt"));
        wiremock.register(WireMock.get(WireMock.urlEqualTo("/v4/spreadsheets/sheet-1/values/A1:B2"))
                .inScenario("retry")
                .whenScenarioStateIs("second attempt")
                .willReturn(WireMock.aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"range\":\"A1:B2\",\"majorDimension\":\"ROWS\",\"values\":[[\"1\",\"2\"]]}")));

        client.getValues("sheet-1", "A1:B2");

        wiremock.verifyThat(2, WireMock.getRequestedFor(WireMock.urlEqualTo("/v4/spreadsheets/sheet-1/values/A1:B2")));
    }

    @Test
    void aPermanentFailureIsNotRetried() {
        wiremock.register(WireMock.get(WireMock.urlEqualTo("/v4/spreadsheets/sheet-1/values/A1:B2"))
                .willReturn(WireMock.aResponse().withStatus(401)));

        assertThrows(ClientWebApplicationException.class, () -> client.getValues("sheet-1", "A1:B2"));

        wiremock.verifyThat(1, WireMock.getRequestedFor(WireMock.urlEqualTo("/v4/spreadsheets/sheet-1/values/A1:B2")));
    }
}
