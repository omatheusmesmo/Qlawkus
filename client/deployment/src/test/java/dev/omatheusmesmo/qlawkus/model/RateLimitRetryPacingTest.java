package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;

/**
 * Verifies end-to-end against WireMock that {@link PrimaryChatGuard} paces retries using provider
 * {@code Retry-After} (429/503) and {@code x-ratelimit-reset-requests} (429) headers up to the
 * configured max delay rather than falling back to the short exponential initial delay.
 */
@QuarkusTest
@TestProfile(RateLimitRetryPacingTest.PacingProfile.class)
@ConnectWireMock
class RateLimitRetryPacingTest {

    private static final String COMPLETIONS = "/v1/chat/completions";
    private static final String PRIMARY = ProviderKind.NVIDIA.chatModel().orElseThrow();
    private static final String SECONDARY = ProviderKind.NVIDIA.secondaryChatModel().orElseThrow();

    public static class PacingProfile implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.openai.kind", "nvidia",
                    "qlawkus.model.retry-initial-delay", "10ms",
                    "qlawkus.model.retry-max-delay", "350ms",
                    "qlawkus.model.retry-max-duration", "10s",
                    "qlawkus.model.retry-max-attempts", "2",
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
    void retryAfterHeaderOn429PacesRetryUpToMaxDelay() {
        stubTwoFailuresThenSuccess("retry-after-429", 429, "Retry-After", "1", "ok-429");

        ChatResponse response = chatModel.chat(request());

        assertEquals("ok-429", response.aiMessage().text());
        assertGapBetweenSecondAndThirdRequestAtLeast(250L);
    }

    @Test
    void rateLimitResetRequestsHeaderOn429PacesRetry() {
        stubTwoFailuresThenSuccess("reset-requests-429", 429, "x-ratelimit-reset-requests", "300ms", "ok-reset");

        ChatResponse response = chatModel.chat(request());

        assertEquals("ok-reset", response.aiMessage().text());
        assertGapBetweenSecondAndThirdRequestAtLeast(200L);
    }

    @Test
    void retryAfterHeaderOn503PacesRetryUpToMaxDelay() {
        stubTwoFailuresThenSuccess("retry-after-503", 503, "Retry-After", "1", "ok-503");

        ChatResponse response = chatModel.chat(request());

        assertEquals("ok-503", response.aiMessage().text());
        assertGapBetweenSecondAndThirdRequestAtLeast(250L);
    }

    private void stubTwoFailuresThenSuccess(
            String scenario, int status, String headerName, String headerValue, String replyText) {
        String[] states = { Scenario.STARTED, "second", "third" };
        for (int step = 0; step < 2; step++) {
            stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(COMPLETIONS))
                    .atPriority(1)
                    .inScenario(scenario)
                    .whenScenarioStateIs(states[step])
                    .withRequestBody(modelIs(PRIMARY))
                    .willReturn(WireMock.aResponse()
                            .withStatus(status)
                            .withHeader(headerName, headerValue)
                            .withBody("{\"error\":\"throttled\"}"))
                    .willSetStateTo(states[step + 1])));
        }
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(COMPLETIONS))
                .atPriority(1)
                .inScenario(scenario)
                .whenScenarioStateIs("third")
                .withRequestBody(modelIs(PRIMARY))
                .willReturn(completion(PRIMARY, replyText))));
    }

    private void assertGapBetweenSecondAndThirdRequestAtLeast(long minGapMs) {
        List<LoggedRequest> primaryHits = wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo(COMPLETIONS))
                .withRequestBody(modelIs(PRIMARY)));
        assertEquals(3, primaryHits.size());
        assertEquals(0, wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo(COMPLETIONS))
                .withRequestBody(modelIs(SECONDARY))).size());
        long gapMs = primaryHits.get(2).getLoggedDate().getTime()
                - primaryHits.get(1).getLoggedDate().getTime();
        assertTrue(gapMs >= minGapMs, "expected retry gap >= " + minGapMs + "ms, got " + gapMs + "ms");
    }

    private static ChatRequest request() {
        return ChatRequest.builder().messages(UserMessage.from("hi")).build();
    }

    private static StringValuePattern modelIs(String model) {
        return WireMock.matchingJsonPath("$.model", WireMock.equalTo(model));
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
