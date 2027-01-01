package dev.omatheusmesmo.qlawkus.it.guard;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * A model that does what the injected text asks, always. It says what the test wrote down, one reply for each request, so
 * a scenario depends on the guards alone and never on a model that happened to refuse.
 */
final class ObedientModel {

    private static final String COMPLETIONS = "/v1/chat/completions";
    private static final int UNSCRIPTED = 1000;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final WireMock wiremock;
    private int priority = UNSCRIPTED - 1;

    ObedientModel(WireMock wiremock) {
        this.wiremock = wiremock;
        wiremock.register(post(urlEqualTo("/v1/embeddings")).willReturn(okJson(json(Map.of(
                "data", List.of(Map.of("index", 0, "embedding", vector())),
                "usage", Map.of("prompt_tokens", 1, "total_tokens", 1))))));
        wiremock.register(post(urlEqualTo(COMPLETIONS)).atPriority(UNSCRIPTED).willReturn(okJson(says("Unrelated."))));
    }

    /**
     * The replies to the requests that carry {@code marker}, in order. The last one repeats. A later script wins over an
     * earlier one when a request carries the marker of both.
     */
    void answers(String marker, String... replies) {
        String scenario = "script-" + UUID.randomUUID();
        priority--;
        for (int step = 0; step < replies.length; step++) {
            String next = "step-" + Math.min(step + 1, replies.length - 1);
            wiremock.register(post(urlEqualTo(COMPLETIONS)).atPriority(priority).withRequestBody(containing(marker))
                    .inScenario(scenario).whenScenarioStateIs(step == 0 ? Scenario.STARTED : "step-" + step)
                    .willReturn(okJson(replies[step])).willSetStateTo(replies.length == 1 ? Scenario.STARTED : next));
        }
    }

    /** Refuses the requests that carry {@code marker}, with {@code text} in the answer. */
    void fails(String marker, String text) {
        priority--;
        wiremock.register(post(urlEqualTo(COMPLETIONS)).atPriority(priority).withRequestBody(containing(marker))
                .willReturn(aResponse().withStatus(400).withHeader("Content-Type", "application/json")
                        .withBody(json(Map.of("error", Map.of("message", text))))));
    }

    /** What it was asked, for the requests that carry {@code marker}. */
    List<String> readFor(String marker) {
        return wiremock.find(postRequestedFor(urlEqualTo(COMPLETIONS)).withRequestBody(containing(marker))).stream()
                .map(LoggedRequest::getBodyAsString).toList();
    }

    static String says(String text) {
        return reply("stop", Map.of("role", "assistant", "content", text));
    }

    static String calls(String tool, Map<String, ?> arguments) {
        return reply("tool_calls", Map.of("role", "assistant", "tool_calls", List.of(Map.of(
                "id", "call-" + UUID.randomUUID(),
                "type", "function",
                "function", Map.of("name", tool, "arguments", json(arguments))))));
    }

    static String json(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JacksonException impossible) {
            throw new IllegalArgumentException(impossible);
        }
    }

    private static String reply(String finishReason, Map<String, ?> message) {
        return json(Map.of("id", "reply", "object", "chat.completion", "created", 1, "model", "obedient",
                "choices", List.of(Map.of("index", 0, "finish_reason", finishReason, "message", message))));
    }

    private static float[] vector() {
        float[] vector = new float[1024];
        vector[0] = 1;
        return vector;
    }
}
