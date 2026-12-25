package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Pins that a tool name the model makes up does not end the turn on the {@link AgentService} path: the miss goes
 * back to the model as an error result, and the model can then call a real tool and answer. Before the fix the
 * upstream default raised on the first unknown name and the whole turn, with the work it had done, was lost.
 */
@QuarkusTest
@ConnectWireMock
class UnknownToolContinuesTurnTest {

    private static final String TS = "2026-04-25T00:00:00Z";
    private static final String FINAL_REPLY = "recovered after the unknown tool";

    WireMock wiremock;

    @Inject
    AgentService agent;

    @Test
    void anUnknownToolNameGoesBackToTheModelAndTheTurnGoesOn() {
        String token = "unknown-tool-" + UUID.randomUUID();
        String conversation = "unknown-tool-conversation-" + UUID.randomUUID();
        String scenario = "unknown-" + token;
        stubEmbeddings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).inScenario(scenario)
                .whenScenarioStateIs(Scenario.STARTED)
                .withRequestBody(WireMock.containing(token))
                .willSetStateTo("asked-valid")
                .willReturn(WireMock.okJson(toolCall("does_not_exist", "{\"x\":\"y\"}"))));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).inScenario(scenario)
                .whenScenarioStateIs("asked-valid")
                .withRequestBody(WireMock.containing("there is no tool named"))
                .withRequestBody(WireMock.containing("does_not_exist"))
                .willSetStateTo("answered")
                .willReturn(WireMock.okJson(toolCall("searchMemories", "{\"query\":\"anything\"}"))));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).inScenario(scenario)
                .whenScenarioStateIs("answered")
                .withRequestBody(WireMock.containing(token))
                .willReturn(WireMock.okJson(textReply(FINAL_REPLY))));

        String reply = agent.chatSync(conversation, "run " + token);

        assertEquals(FINAL_REPLY, reply);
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

    private static String textReply(String text) {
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
