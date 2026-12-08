package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;

import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.logging.Problems;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * A describe of a real token-endpoint failure names the OAuth code, and leaves the body readable so the
 * tool's own diagnostic, which runs after the log line, still sees the response.
 */
@QuarkusTest
@ConnectWireMock
class TokenEndpointProblemTest {

    WireMock wiremock;

    @Inject
    @RestClient
    GoogleDeviceFlowClient client;

    @BeforeEach
    void resetWiremock() {
        wiremock.resetToDefaultMappings();
        wiremock.resetScenarios();
    }

    @Test
    void theOAuthCodeIsNamedAndTheBodyStaysReadable() {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token"))
                .willReturn(WireMock.aResponse().withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody(
                                "{\"error\":\"invalid_grant\",\"error_description\":\"Token has been expired or revoked.\"}")));

        WebApplicationException failure = assertThrows(WebApplicationException.class,
                () -> client.refreshAccessToken("client-id", "client-secret", "refresh-token", "refresh_token"));

        assertEquals("ClientWebApplicationException, HTTP 400, invalid_grant", Problems.describe(failure));
        assertEquals("invalid_grant", Problems.code(failure));
        String body = failure.getResponse().readEntity(String.class);
        assertTrue(body.contains("Token has been expired or revoked."), body);
    }
}
