package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;

import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import io.smallrye.faulttolerance.api.CircuitBreakerState;

/**
 * A primary that accepts the connection and never answers, driven through the real
 * {@link FallbackChatModel} against one WireMock. The client timeout is short so the test pays it
 * once; what is proven is how many requests each tier receives on the wire.
 */
@QuarkusTest
@TestProfile(PrimaryTimeoutFallbackTest.ShortClientTimeout.class)
@ConnectWireMock
class PrimaryTimeoutFallbackTest {

    private static final String COMPLETIONS = "/v1/chat/completions";
    private static final String PRIMARY = ProviderKind.NVIDIA.chatModel().orElseThrow();
    private static final String SECONDARY = ProviderKind.NVIDIA.secondaryChatModel().orElseThrow();

    public static class ShortClientTimeout implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.openai.kind", "nvidia",
                    "qlawkus.model.circuit-breaker-reset-timeout", "60s",
                    "quarkus.langchain4j.openai.\"primary\".timeout", "1s",
                    "quarkus.langchain4j.\"primary\".chat-model.provider", "openai");
        }
    }

    WireMock wiremock;

    @Inject
    ChatModel chatModel;

    @Inject
    PrimaryCircuit primaryCircuit;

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
    void aPrimaryThatNeverAnswersCostsOneTimeoutBeforeTheSecondaryAnswers() {
        stubSilent(PRIMARY);
        stubCompletion(SECONDARY, "from-secondary");

        ChatResponse response = chatModel.chat(request());

        assertEquals("from-secondary", response.aiMessage().text());
        assertEquals(1, hits(PRIMARY), "a request that timed out is not sent again");
        assertEquals(1, hits(SECONDARY));
    }

    /**
     * The provider client repeats a 5xx once by itself, so each attempt of the guard is two requests on
     * the wire: four 503 answers are two attempts, and the fifth request, the third attempt, succeeds.
     */
    @Test
    void aPrimaryThatFailsFastIsRetriedByTheGuardAndTheSecondaryIsNeverTouched() {
        String scenario = "flaky";
        String[] states = { Scenario.STARTED, "second", "third", "fourth", "fifth" };
        for (int step = 0; step < 4; step++) {
            stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(COMPLETIONS))
                    .atPriority(1)
                    .inScenario(scenario)
                    .whenScenarioStateIs(states[step])
                    .withRequestBody(modelIs(PRIMARY))
                    .willReturn(WireMock.aResponse().withStatus(503).withBody("{\"error\":\"overloaded\"}"))
                    .willSetStateTo(states[step + 1])));
        }
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(COMPLETIONS))
                .atPriority(1)
                .inScenario(scenario)
                .whenScenarioStateIs("fifth")
                .withRequestBody(modelIs(PRIMARY))
                .willReturn(completion(PRIMARY, "from-primary"))));

        ChatResponse response = chatModel.chat(request());

        assertEquals("from-primary", response.aiMessage().text());
        assertEquals(5, hits(PRIMARY));
        assertEquals(0, hits(SECONDARY));
    }

    @Test
    void aPrimaryThatKeepsTimingOutOpensTheCircuitAndTheNextCallNeverReachesIt() {
        stubSilent(PRIMARY);
        stubCompletion(SECONDARY, "from-secondary");

        for (int call = 0; call < 3; call++) {
            chatModel.chat(request());
        }

        assertEquals(CircuitBreakerState.OPEN,
                CircuitBreakerMaintenance.get().currentState(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT));
        assertTrue(primaryCircuit.isOpen());
        assertEquals(3, hits(PRIMARY));

        chatModel.chat(request());

        assertEquals(3, hits(PRIMARY));
        assertEquals(4, hits(SECONDARY));

        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT);
        assertFalse(primaryCircuit.isOpen());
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

    private void stubSilent(String model) {
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(COMPLETIONS))
                .atPriority(1)
                .withRequestBody(modelIs(model))
                .willReturn(WireMock.aResponse().withStatus(200).withFixedDelay(8000))));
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
