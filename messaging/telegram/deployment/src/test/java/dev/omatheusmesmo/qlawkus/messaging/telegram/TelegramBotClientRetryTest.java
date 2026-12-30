package dev.omatheusmesmo.qlawkus.messaging.telegram;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.jboss.resteasy.reactive.ClientWebApplicationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Transient failures (429, 5xx, network) are retried with backoff; permanent failures (a bad token,
 * for instance) are not, since retrying those cannot succeed and only delays surfacing the real
 * problem. Does not touch {@link TelegramBotClient#getUpdates}'s long-polling semantics - see the
 * class javadoc there.
 */
@QuarkusTest
@ConnectWireMock
class TelegramBotClientRetryTest {

    private static final String ALLOWED_UPDATES = "[\"message\",\"callback_query\",\"message_reaction\"]";

    WireMock wiremock;

    @Inject
    @RestClient
    TelegramBotClient client;

    @BeforeEach
    void resetWiremock() {
        wiremock.resetToDefaultMappings();
        wiremock.resetScenarios();
    }

    @Test
    void aTransientFailureIsRetriedUntilSuccess() {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/bottest-token/sendMessage"))
                .inScenario("retry")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(WireMock.aResponse().withStatus(503))
                .willSetStateTo("second attempt"));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/bottest-token/sendMessage"))
                .inScenario("retry")
                .whenScenarioStateIs("second attempt")
                .willReturn(WireMock.aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":true}")));

        client.sendMessage("test-token",
                new TelegramBotClient.SendMessageRequest("123", "hello", null));

        wiremock.verifyThat(2, WireMock.postRequestedFor(WireMock.urlEqualTo("/bottest-token/sendMessage")));
    }

    @Test
    void registersTheWebhookWithTheTelegramSecretTokenField() {
        String path = "/bottest-token/setWebhook";
        String url = "https://bot.example.test/api/webhook/telegram";
        String secret = "test-hook_secret";
        wiremock.register(WireMock.post(WireMock.urlEqualTo(path))
                .willReturn(WireMock.okJson("{\"ok\":true,\"result\":true}")));

        var response = client.setWebhook("test-token", new TelegramBotClient.SetWebhookRequest(url, secret))
                .await().indefinitely();

        assertTrue(response.ok() && response.result());
        wiremock.verifyThat(WireMock.postRequestedFor(WireMock.urlEqualTo(path))
                .withRequestBody(WireMock.matchingJsonPath("$.url", WireMock.equalTo(url)))
                .withRequestBody(WireMock.matchingJsonPath("$.secret_token", WireMock.equalTo(secret)))
                .withRequestBody(WireMock.matchingJsonPath("$.allowed_updates",
                        WireMock.equalToJson(ALLOWED_UPDATES))));
    }

    @Test
    void pollingAsksForReactionsNextToMessagesAndButtons() {
        wiremock.register(WireMock.get(WireMock.urlPathEqualTo("/bottest-token/getUpdates"))
                .willReturn(WireMock.okJson("{\"ok\":true,\"result\":[]}")));

        assertTrue(client.getUpdates("test-token", 3, 25).ok());

        wiremock.verifyThat(WireMock.getRequestedFor(WireMock.urlPathEqualTo("/bottest-token/getUpdates"))
                .withQueryParam("offset", WireMock.equalTo("3"))
                .withQueryParam("allowed_updates", WireMock.equalToJson(ALLOWED_UPDATES)));
    }

    @Test
    void aPermanentFailureIsNotRetried() {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/bottest-token/sendMessage"))
                .willReturn(WireMock.aResponse().withStatus(401)));

        assertThrows(ClientWebApplicationException.class,
                () -> client.sendMessage("test-token",
                        new TelegramBotClient.SendMessageRequest("123", "hello", null)));

        wiremock.verifyThat(1, WireMock.postRequestedFor(WireMock.urlEqualTo("/bottest-token/sendMessage")));
    }
}
