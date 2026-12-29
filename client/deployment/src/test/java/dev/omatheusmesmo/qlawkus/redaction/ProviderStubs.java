package dev.omatheusmesmo.qlawkus.redaction;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;

import dev.omatheusmesmo.qlawkus.model.ProviderKind;
import tools.jackson.databind.json.JsonMapper;

/** The endpoints of the three tiers on one WireMock, and the bodies they received. */
final class ProviderStubs {

    static final String COMPLETIONS = "/v1/chat/completions";
    static final String EMBEDDINGS = "/v1/embeddings";
    static final String OLLAMA_CHAT = "/api/chat";
    static final String PRIMARY = ProviderKind.NVIDIA.chatModel().orElseThrow();
    static final String SECONDARY = ProviderKind.NVIDIA.secondaryChatModel().orElseThrow();

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final WireMock wiremock;
    private final List<StubMapping> stubs = new ArrayList<>();

    ProviderStubs(WireMock wiremock) {
        this.wiremock = wiremock;
        wiremock.resetRequests();
    }

    void remove() {
        stubs.forEach(wiremock::removeStubMapping);
        stubs.clear();
    }

    List<String> bodies(String path) {
        return wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo(path))).stream()
                .map(request -> request.getBodyAsString()).toList();
    }

    void down(String model) {
        completions(model, 503, "application/json", "{\"error\":\"overloaded\"}");
    }

    void answers(String model, String message) {
        completions(model, 200, "application/json", """
                {"id":"c1","object":"chat.completion","created":1,"model":"%s",
                 "choices":[{"index":0,"message":%s,"finish_reason":"stop"}],
                 "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
                """.formatted(model, message));
    }

    void streams(String model, List<String> pieces) {
        String events = pieces.stream()
                .map(piece -> "data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,\"model\":\"" + model
                        + "\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":" + quoted(piece)
                        + "},\"finish_reason\":null}]}\n\n")
                .collect(Collectors.joining());
        completions(model, 200, "text/event-stream", events
                + "data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,\"model\":\"" + model
                + "\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n");
    }

    void ollamaAnswers(String text) {
        register(WireMock.post(WireMock.urlEqualTo(OLLAMA_CHAT)).willReturn(WireMock.aResponse()
                .withStatus(200).withHeader("Content-Type", "application/json")
                .withBody("{\"model\":\"m\",\"created_at\":\"2026-10-26T00:00:00Z\",\"message\":{\"role\":\"assistant\","
                        + "\"content\":" + quoted(text) + "},\"done\":true,\"done_reason\":\"stop\"}")));
    }

    static String quoted(String text) {
        return JSON.writeValueAsString(text);
    }

    private void completions(String model, int status, String type, String body) {
        register(WireMock.post(WireMock.urlEqualTo(COMPLETIONS))
                .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(model)))
                .willReturn(WireMock.aResponse().withStatus(status).withHeader("Content-Type", type).withBody(body)));
    }

    private void register(MappingBuilder stub) {
        stubs.add(wiremock.register(stub.atPriority(1)));
    }
}
