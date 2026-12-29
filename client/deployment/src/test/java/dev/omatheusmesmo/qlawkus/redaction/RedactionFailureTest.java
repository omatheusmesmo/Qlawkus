package dev.omatheusmesmo.qlawkus.redaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.model.ModelFallbackConfig;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import io.smallrye.faulttolerance.api.CircuitBreakerState;

/** Values that cannot be hidden stop the request: no provider receives it, on any path. */
@QuarkusTest
@TestProfile(RedactionFailureTest.RunawayPattern.class)
@ConnectWireMock
class RedactionFailureTest {

    private static final String HOSTILE = "a".repeat(40) + "!";

    public static class RunawayPattern implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.openai.kind", "nvidia",
                    "quarkus.langchain4j.\"primary\".chat-model.provider", "openai",
                    "qlawkus.redaction.enabled", "true",
                    "qlawkus.redaction.budget", "150ms",
                    "qlawkus.redaction.patterns.\"RUNAWAY\"", "(.*a){20}$");
        }
    }

    WireMock wiremock;

    @Inject
    ChatModel chat;

    @Inject
    StreamingChatModel streaming;

    @Inject
    AgentRunner agent;

    private ProviderStubs stubs;

    @BeforeEach
    void start() {
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT);
        stubs = new ProviderStubs(wiremock);
        stubs.answers(ProviderStubs.PRIMARY, "{\"role\":\"assistant\",\"content\":\"sent\"}");
        stubs.answers(ProviderStubs.SECONDARY, "{\"role\":\"assistant\",\"content\":\"sent\"}");
        stubs.ollamaAnswers("sent");
    }

    @AfterEach
    void removeStubs() {
        stubs.remove();
    }

    @Test
    void theSynchronousRequestIsNotSent() {
        long startedAt = System.nanoTime();

        RedactionFailedException failure = assertThrows(RedactionFailedException.class, () -> chat.chat(HOSTILE));

        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt) < 1_000, "one attempt, not three");
        assertExplained(failure.getMessage());
        assertNothingSent();
    }

    @Test
    void theStreamedRequestIsNotSent() {
        CompletableFuture<ChatResponse> done = new CompletableFuture<>();
        streaming.chat(HOSTILE, new StreamingChatResponseHandler() {
            @Override
            public void onCompleteResponse(ChatResponse response) {
                done.complete(response);
            }

            @Override
            public void onError(Throwable error) {
                done.completeExceptionally(error);
            }
        });

        ExecutionException failure = assertThrows(ExecutionException.class, () -> done.get(10, TimeUnit.SECONDS));

        assertExplained(assertInstanceOf(RedactionFailedException.class, failure.getCause()).getMessage());
        assertNothingSent();
    }

    @Test
    void theOwnerReadsWhyInsteadOfAnError() {
        assertExplained(agent.chat("redaction-failure", HOSTILE));
        assertNothingSent();
    }

    private static void assertExplained(String message) {
        assertTrue(message.contains("RUNAWAY"), message);
        assertTrue(message.contains("qlawkus.redaction.patterns"), message);
        assertFalse(message.contains("aaaa"), message);
    }

    private void assertNothingSent() {
        assertEquals(List.of(), stubs.bodies(ProviderStubs.COMPLETIONS));
        assertEquals(List.of(), stubs.bodies(ProviderStubs.OLLAMA_CHAT));
        assertEquals(CircuitBreakerState.CLOSED,
                CircuitBreakerMaintenance.get().currentState(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT));
    }
}
