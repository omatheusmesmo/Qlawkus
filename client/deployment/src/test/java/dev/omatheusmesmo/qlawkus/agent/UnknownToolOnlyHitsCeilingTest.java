package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Pins that a model which only ever invents tool names still stops: every unknown name is a tool round, so the
 * tool ceiling ends the turn instead of the loop running for ever.
 */
@QuarkusTest
@ConnectWireMock
class UnknownToolOnlyHitsCeilingTest {

    private static final String TS = "2026-04-25T00:00:00Z";
    private static final int ROUNDS = 105;

    WireMock wiremock;

    @Inject
    AgentService agent;

    @Test
    void aModelThatOnlyInventsToolNamesStopsAtTheCeiling() {
        String token = "unknown-ceiling-" + UUID.randomUUID();
        String conversation = "unknown-ceiling-conversation-" + UUID.randomUUID();
        String scenario = "unknown-ceiling-" + token;
        stubEmbeddings();
        for (int round = 0; round < ROUNDS; round++) {
            wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).inScenario(scenario)
                    .whenScenarioStateIs(stateBefore(round))
                    .withRequestBody(WireMock.containing(token))
                    .willSetStateTo(stateBefore(round + 1))
                    .willReturn(WireMock.okJson(toolCall("invented_" + round, "{}"))));
        }

        RuntimeException failure = assertThrows(RuntimeException.class, () -> agent.chatSync(conversation, "run " + token));

        assertTrue(failure.getMessage().contains("exceeded 100 sequential tool executions"), failure.getMessage());
        wiremock.verify(WireMock.moreThan(50), WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing("there is no tool named")));
    }

    private static String stateBefore(int round) {
        return round == 0 ? Scenario.STARTED : "after-round-" + round;
    }

    private static String toolCall(String tool, String arguments) {
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"" + tool + "\","
                + "\"arguments\":" + arguments + "}}]},"
                + "\"done\":true,\"done_reason\":\"stop\",\"prompt_eval_count\":5,\"eval_count\":3}";
    }

    private static String unusedTextReply(String text) {
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"" + text
                + "\"},\"done\":true,\"done_reason\":\"stop\",\"prompt_eval_count\":9,\"eval_count\":4}";
    }

    private void stubEmbeddings() {
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed")).willReturn(WireMock.okJson(
                "{\"model\":\"x\",\"embeddings\":[" + vector(768) + "],\"total_duration\":0}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.okJson(
                "{\"data\":[{\"embedding\":" + vector(1024)
                        + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
    }

    private static String vector(int size) {
        StringBuilder embedding = new StringBuilder("[");
        for (int i = 0; i < size; i++) {
            embedding.append(i > 0 ? "," : "").append("0.01");
        }
        return embedding.append("]").toString();
    }
}
