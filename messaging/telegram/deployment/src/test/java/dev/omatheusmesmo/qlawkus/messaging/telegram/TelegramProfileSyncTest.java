package dev.omatheusmesmo.qlawkus.messaging.telegram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import jakarta.inject.Inject;

import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.messaging.logging.MessagingLogCapture;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@ConnectWireMock
class TelegramProfileSyncTest {

    private static final String TOKEN = "test-token";
    private static final String BOT = "/bot" + TOKEN;
    private static final String SHORT_DESCRIPTION = "Your own agent, on your own machine.";

    WireMock wiremock;

    @Inject
    TelegramProfileSync profileSync;

    private final ObjectMapper mapper = new ObjectMapper();

    @Inject
    @RestClient
    TelegramBotClient botClient;

    @BeforeEach
    void resetWiremock() {
        wiremock.resetToDefaultMappings();
        wiremock.resetScenarios();
        wiremock.resetRequests();
    }

    @Test
    void aValueTheBotDoesNotHoldIsWrittenAndTheMatchingOnesAreLeftAlone() {
        getReturns("getMyName", "{\"ok\":true,\"result\":{\"name\":\"Old name\"}}");
        getReturns("getMyDescription", "{\"ok\":true,\"result\":{\"description\":\"\"}}");
        getReturns("getMyShortDescription", "{\"ok\":true,\"result\":{\"short_description\":\"" + SHORT_DESCRIPTION + "\"}}");
        getReturns("getMyCommands", "{\"ok\":true,\"result\":[]}");
        postAccepts("setMyName");
        postAccepts("setMyDescription");
        postAccepts("setMyCommands");

        TelegramProfileSync.ProfileSyncResult result = profileSync.sync(TOKEN);

        assertEquals(List.of("name", "description", "commands"), result.updated());
        assertEquals(List.of(), result.failed());
        wiremock.verifyThat(1, WireMock.postRequestedFor(WireMock.urlEqualTo(BOT + "/setMyName"))
                .withRequestBody(WireMock.equalToJson("{\"name\":\"Qlawkus\"}")));
        wiremock.verifyThat(0, WireMock.postRequestedFor(WireMock.urlEqualTo(BOT + "/setMyShortDescription")));
        wiremock.verifyThat(1, WireMock.postRequestedFor(WireMock.urlEqualTo(BOT + "/setMyCommands"))
                .withRequestBody(WireMock.matchingJsonPath("$.commands[0].command", WireMock.equalTo("approve"))));
    }

    @Test
    void aProfileAlreadyInSyncMakesNoWriteAtAll() throws Exception {
        getReturns("getMyName", "{\"ok\":true,\"result\":{\"name\":\"Qlawkus\"}}");
        getReturns("getMyDescription", "{\"ok\":true,\"result\":{\"description\":"
                + mapper.writeValueAsString(TelegramProfileSync.description("Qlawkus")) + "}}");
        getReturns("getMyShortDescription", "{\"ok\":true,\"result\":{\"short_description\":\"" + SHORT_DESCRIPTION + "\"}}");
        getReturns("getMyCommands", "{\"ok\":true,\"result\":" + mapper.writeValueAsString(TelegramProfileSync.COMMANDS) + "}");

        TelegramProfileSync.ProfileSyncResult result = profileSync.sync(TOKEN);

        assertTrue(result.updated().isEmpty());
        assertTrue(result.failed().isEmpty());
        wiremock.verifyThat(0, WireMock.postRequestedFor(WireMock.urlPathMatching(BOT + "/set.*")));
    }

    @Test
    void aRejectedTokenFailsEveryStepWithoutThrowingAndLogsOneWarning() {
        getReturns("getMyName", 401, "{\"ok\":false,\"error_code\":401,\"description\":\"Unauthorized\"}");
        getReturns("getMyDescription", 401, "{\"ok\":false,\"error_code\":401,\"description\":\"Unauthorized\"}");
        getReturns("getMyShortDescription", 401, "{\"ok\":false,\"error_code\":401,\"description\":\"Unauthorized\"}");
        getReturns("getMyCommands", 401, "{\"ok\":false,\"error_code\":401,\"description\":\"Unauthorized\"}");

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            TelegramProfileSync.ProfileSyncResult result = profileSync.sync(TOKEN);

            assertEquals(List.of("name", "description", "short description", "commands"), result.failed());
            assertTrue(result.updated().isEmpty());
            List<MessagingLogCapture.Line> warnings = logs.containing("profile sync failed");
            assertEquals(1, warnings.size());
            assertTrue(warnings.getFirst().message().contains("Check the Telegram bot token."));
        }
    }

    @Test
    void theCommandMenuIsWrittenAsTheOwnerCommandList() {
        getReturns("getMyCommands", "{\"ok\":true,\"result\":[]}");
        postAccepts("setMyCommands");

        profileSync.sync(TOKEN);

        wiremock.verifyThat(1, WireMock.postRequestedFor(WireMock.urlEqualTo(BOT + "/setMyCommands"))
                .withRequestBody(WireMock.matchingJsonPath("$.commands[1].command", WireMock.equalTo("deny")))
                .withRequestBody(WireMock.matchingJsonPath("$.commands[2].command", WireMock.equalTo("verbose")))
                .withRequestBody(WireMock.matchingJsonPath("$.commands[3].command", WireMock.equalTo("reset"))));
    }

    @Test
    void aReactionIsSentAsOneEmojiReactionOnTheOwnersMessage() {
        postAccepts("setMessageReaction");

        botClient.setMessageReaction(TOKEN, new TelegramBotClient.SetMessageReactionRequest("42", 900L,
                List.of(TelegramBotClient.ReactionType.ofEmoji("\uD83D\uDC40"))));

        wiremock.verifyThat(1, WireMock.postRequestedFor(WireMock.urlEqualTo(BOT + "/setMessageReaction"))
                .withRequestBody(WireMock.equalToJson("{\"chat_id\":\"42\",\"message_id\":900,"
                        + "\"reaction\":[{\"type\":\"emoji\",\"emoji\":\"\uD83D\uDC40\"}]}")));
    }

    private void getReturns(String method, String body) {
        getReturns(method, 200, body);
    }

    private void getReturns(String method, int status, String body) {
        wiremock.register(WireMock.get(WireMock.urlEqualTo(BOT + "/" + method))
                .willReturn(WireMock.aResponse().withStatus(status)
                        .withHeader("Content-Type", "application/json").withBody(body)));
    }

    private void postAccepts(String method) {
        wiremock.register(WireMock.post(WireMock.urlEqualTo(BOT + "/" + method))
                .willReturn(WireMock.aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json").withBody("{\"ok\":true,\"result\":true}")));
    }
}
