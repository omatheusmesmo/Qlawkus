package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;

import dev.omatheusmesmo.qlawkus.model.ModelProblems;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Pins that the exception a turn raises at the tool ceiling is recognized as the ceiling, with the limit it
 * names. The library gives that exception no type of its own, so the recognition reads its message: this test
 * drives the real ceiling through the declarative agent instead of building the exception by hand, so a
 * library upgrade that rewords the message fails here.
 */
@QuarkusTest
@ConnectWireMock
class ToolCeilingRecognitionTest {

    private static final String TS = "2026-04-25T00:00:00Z";
    private static final int TOOL_ROUNDS = 105;

    WireMock wiremock;

    @Inject
    AgentRunner runner;

    @Test
    void theExceptionAtTheCeilingIsRecognizedWithItsLimit() {
        String token = "ceiling-" + UUID.randomUUID();
        String conversation = "ceiling-conversation-" + UUID.randomUUID();
        stubToolRounds(token);

        RuntimeException failure = assertThrows(RuntimeException.class, () -> runner.chat(conversation, "run " + token));

        assertTrue(ModelProblems.isToolCeiling(failure), failure.getMessage());
        assertEquals(Optional.of(AgentToolLimits.MAX_SEQUENTIAL_TOOL_INVOCATIONS), ModelProblems.toolCeilingLimit(failure));
    }

    @Test
    void otherFailuresAreNotTheCeiling() {
        assertFalse(ModelProblems.isToolCeiling(new RuntimeException("connection reset")));
        assertFalse(ModelProblems.isToolCeiling(null));
        assertEquals(Optional.empty(), ModelProblems.toolCeilingLimit(new RuntimeException("connection reset")));
    }

    @Test
    void theStreamingWordingOfTheCeilingIsRecognizedToo() {
        RuntimeException failure = new RuntimeException("wrapped",
                new RuntimeException("Something is wrong, exceeded 7 tool calling round trips (maxToolCallingRoundTrips)"));

        assertTrue(ModelProblems.isToolCeiling(failure));
        assertEquals(Optional.of(7), ModelProblems.toolCeilingLimit(failure));
    }

    private void stubToolRounds(String token) {
        String scenario = "tool-rounds-" + token;
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed")).willReturn(WireMock.okJson(
                "{\"model\":\"x\",\"embeddings\":[" + vector(768) + "],\"total_duration\":0}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.okJson(
                "{\"data\":[{\"embedding\":" + vector(1024)
                        + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
        for (int round = 0; round < TOOL_ROUNDS; round++) {
            wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                    .inScenario(scenario)
                    .whenScenarioStateIs(stateBefore(round))
                    .withRequestBody(WireMock.containing(token))
                    .willSetStateTo(stateBefore(round + 1))
                    .willReturn(WireMock.okJson(toolCall(round))));
        }
    }

    private static String stateBefore(int round) {
        return round == 0 ? Scenario.STARTED : "after-round-" + round;
    }

    private static String toolCall(int round) {
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"searchMemories\","
                + "\"arguments\":{\"query\":\"round " + round + "\"}}}]},"
                + "\"done\":true,\"done_reason\":\"stop\",\"prompt_eval_count\":5,\"eval_count\":3}";
    }

    private static String vector(int size) {
        StringBuilder embedding = new StringBuilder("[");
        for (int i = 0; i < size; i++) {
            embedding.append(i > 0 ? "," : "").append("0.01");
        }
        return embedding.append("]").toString();
    }
}
