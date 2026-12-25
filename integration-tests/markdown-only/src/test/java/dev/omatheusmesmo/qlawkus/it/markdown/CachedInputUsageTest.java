package dev.omatheusmesmo.qlawkus.it.markdown;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import jakarta.inject.Inject;

import org.jboss.logmanager.ExtLogRecord;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.agent.AgentStream;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Follows a cached token count from the provider's own JSON to what the owner reads. Each step in between belongs to
 * another library (the usage type, its sum over the tool rounds, the meter), and losing the count in any of them
 * leaves the turn looking as if nothing had been cached.
 */
@QuarkusTest
@ConnectWireMock
class CachedInputUsageTest {

    private static final String MESSAGE = "cached input probe";

    @Inject
    AgentStream stream;

    WireMock wiremock;

    @Test
    void theCachedTokensAProviderReportsReachTheTurnLineAndTheScrape() {
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
        wiremock.register(post(urlEqualTo("/v1/chat/completions")).atPriority(1)
                .withRequestBody(containing("\"stream\""))
                .withRequestBody(containing(MESSAGE))
                .willReturn(aResponse().withHeader("Content-Type", "text/event-stream").withBody(answer())));
        TurnLines lines = new TurnLines();
        Logger logger = Logger.getLogger(AgentTurn.class.getName());
        logger.addHandler(lines);
        try {
            stream.stream("cached-input-usage", MESSAGE).collect().asList().await().atMost(Duration.ofSeconds(30));
        } finally {
            logger.removeHandler(lines);
        }

        assertEquals(1, lines.messages.size(), lines.messages.toString());
        assertTrue(lines.messages.getFirst().contains(" tokens=1000/7 cachedInput=750 (75%) "),
                lines.messages.getFirst());
        String metrics = given().when().get("/q/metrics").then().statusCode(200).extract().asString();
        assertTrue(metrics.lines().anyMatch(line -> line.startsWith("gen_ai_client_token_usage_total{")
                && line.contains("gen_ai_token_type=\"cache_read\"")), metrics);
    }

    private static String answer() {
        String chunk = "data: {\"id\":\"chatcmpl-mock\",\"object\":\"chat.completion.chunk\",\"created\":1677652288,"
                + "\"model\":\"mock\",";
        return chunk + "\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"pong\"},"
                + "\"finish_reason\":null}]}\n\n"
                + chunk + "\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
                + chunk + "\"choices\":[],\"usage\":{\"prompt_tokens\":1000,\"completion_tokens\":7,"
                + "\"total_tokens\":1007,\"prompt_tokens_details\":{\"cached_tokens\":750}}}\n\n"
                + "data: [DONE]\n\n";
    }

    private static final class TurnLines extends Handler {

        private final List<String> messages = new CopyOnWriteArrayList<>();

        @Override
        public void publish(LogRecord entry) {
            String line = entry instanceof ExtLogRecord extended
                    ? extended.getFormattedMessage()
                    : entry.getMessage();
            if (line.contains("conversation=cached-input-usage")) {
                messages.add(line);
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
