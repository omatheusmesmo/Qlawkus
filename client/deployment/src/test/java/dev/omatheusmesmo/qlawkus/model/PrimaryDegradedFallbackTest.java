package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.matching.StringValuePattern;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;

import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;

/**
 * A primary the provider reports as a {@code DEGRADED} function through an HTTP 400, driven through the
 * real {@link FallbackChatModel} against one WireMock: the outage must reach the secondary instead of
 * surfacing as a permanent client error, while a malformed request must still surface.
 */
@QuarkusTest
@TestProfile(PrimaryDegradedFallbackTest.DegradedPrimary.class)
@ConnectWireMock
class PrimaryDegradedFallbackTest {

    private static final String COMPLETIONS = "/v1/chat/completions";
    private static final String PRIMARY = ProviderKind.NVIDIA.chatModel().orElseThrow();
    private static final String SECONDARY = ProviderKind.NVIDIA.secondaryChatModel().orElseThrow();

    public static class DegradedPrimary implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.openai.kind", "nvidia",
                    "qlawkus.model.circuit-breaker-reset-timeout", "60s",
                    "quarkus.langchain4j.\"primary\".chat-model.provider", "openai");
        }
    }

    WireMock wiremock;

    @Inject
    ChatModel chatModel;

    private final List<StubMapping> stubs = new ArrayList<>();

    @BeforeEach
    void reset() {
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT);
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_SECONDARY_CHAT);
        wiremock.resetRequests();
    }

    @AfterEach
    void removeStubs() {
        stubs.forEach(wiremock::removeStubMapping);
        stubs.clear();
    }

    @Test
    void aDegradedPrimaryAnsweredAsABadRequestIsServedBySecondary() {
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(COMPLETIONS))
                .atPriority(1)
                .withRequestBody(modelIs(PRIMARY))
                .willReturn(WireMock.aResponse().withStatus(400).withHeader("Content-Type", "application/json")
                        .withBody(
                                "{\"status\":400,\"title\":\"Bad Request\",\"detail\":\"Function id 'example': DEGRADED function cannot be invoked\"}"))));
        stubCompletion(SECONDARY, "from-secondary");

        ChatResponse response = chatModel.chat(request());

        assertEquals("from-secondary", response.aiMessage().text());
        assertTrue(hits(PRIMARY) >= 1);
        assertEquals(1, hits(SECONDARY));
    }

    @Test
    void aMalformedRequestStillSurfacesInsteadOfSwitchingTier() {
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(COMPLETIONS))
                .atPriority(1)
                .withRequestBody(modelIs(PRIMARY))
                .willReturn(WireMock.aResponse().withStatus(400).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"message\":\"messages must not be empty\"}}"))));
        stubCompletion(SECONDARY, "from-secondary");

        assertThrows(InvalidRequestException.class, () -> chatModel.chat(request()));

        assertEquals(1, hits(PRIMARY));
        assertEquals(0, hits(SECONDARY));
    }

    private static ChatRequest request() {
        return ChatRequest.builder().messages(UserMessage.from("hi")).build();
    }

    private int hits(String model) {
        return wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo(COMPLETIONS))
                .withRequestBody(modelIs(model))).size();
    }

    private static StringValuePattern modelIs(String model) {
        return WireMock.matchingJsonPath("$.model", WireMock.equalTo(model));
    }

    private void stubCompletion(String model, String text) {
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(COMPLETIONS))
                .atPriority(1)
                .withRequestBody(modelIs(model))
                .willReturn(completion(model, text))));
    }

    private static ResponseDefinitionBuilder completion(String model, String text) {
        return WireMock.aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                        {"id":"c1","object":"chat.completion","created":1,"model":"%s",
                         "choices":[{"index":0,"message":{"role":"assistant","content":"%s"},
                         "finish_reason":"stop"}],
                         "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
                        """.formatted(model, text));
    }
}
