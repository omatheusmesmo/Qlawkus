package dev.omatheusmesmo.qlawkus.health;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import jakarta.inject.Inject;

import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.model.EmbeddingGuard;
import dev.omatheusmesmo.qlawkus.model.FallbackChatModel;
import dev.omatheusmesmo.qlawkus.model.FallbackEmbeddingModel;
import dev.omatheusmesmo.qlawkus.model.FallbackStreamingChatModel;
import dev.omatheusmesmo.qlawkus.model.ModelFallbackConfig;
import dev.omatheusmesmo.qlawkus.model.PermanentFailures;
import dev.omatheusmesmo.qlawkus.model.PrimaryChatGuard;
import dev.omatheusmesmo.qlawkus.model.SecondaryChatGuard;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.model.WorkloadGuards;
import dev.omatheusmesmo.qlawkus.redaction.Redaction;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import io.smallrye.faulttolerance.api.CircuitBreakerState;

/**
 * A permanent answer from the primary provider (a retired model, a revoked key, a wrong model name)
 * never opens a breaker and never reaches the fallback, so before this check a provider that failed
 * every turn left readiness UP. These tests pin the signal that replaced that blind spot: consecutive
 * permanent chat failures on the interactive workload take the check DOWN, naming the status, and a single
 * success clears it. The embedding surface is reported and never flips the status, because a turn goes on
 * without its memory lookup.
 *
 * <p>
 * The test profile keeps the default threshold of 3.
 */
@QuarkusTest
class ModelReadinessPermanentFailureTest {

    private static final int THRESHOLD = 3;

    @Inject
    @Readiness
    ModelReadinessCheck readiness;

    @Inject
    PrimaryChatGuard chatGuard;

    @Inject
    SecondaryChatGuard secondaryGuard;

    @Inject
    EmbeddingGuard embeddingGuard;

    @Inject
    WorkloadGuards workloads;

    @Inject
    PermanentFailures failures;

    /** Work an earlier test left behind can hold the only place of the batch workload, which rejects and never queues. */
    @BeforeEach
    void clearOutcomes() {
        CircuitBreakerMaintenance.get().resetAll();
        for (String workload : List.of(WorkloadContext.INTERACTIVE, WorkloadContext.BATCH)) {
            await().atMost(Duration.ofSeconds(30)).pollInSameThread().ignoreException(BulkheadException.class)
                    .untilAsserted(() -> WorkloadContext.runAs(workload, () -> {
                        chatGuard.call(() -> response("ok"), () -> response("fallback"));
                        embeddingGuard.call(() -> "vector", () -> "fallback-vector");
                    }));
        }
    }

    @Test
    void consecutivePermanentChatFailuresTakeReadinessDown() {
        failChat(THRESHOLD, permanent(401));

        HealthCheckResponse response = readiness.call();

        assertEquals(HealthCheckResponse.Status.DOWN, response.getStatus(),
                "a primary that answers 401 on every turn cannot serve, whatever its breaker says");
        assertEquals("CLOSED", data(response).get("chatCircuit"),
                "the signal must not depend on the breaker, which a rejected key never opens");
        assertEquals(3L, data(response).get("chatPermanentFailures"));
        assertTrue(String.valueOf(data(response).get("chatError")).contains("401"),
                "the check must name the status so the operator knows what to fix: " + data(response));
    }

    @Test
    void aMissingPrimaryModelStaysUpWhileAnotherTierAnswers() {
        missPrimary(THRESHOLD, () -> response("secondary"));

        HealthCheckResponse response = readiness.call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus(), "the owner is still being answered");
        assertTrue(String.valueOf(data(response).get("chatError")).contains("410"),
                "the owner must still learn that the model is gone: " + data(response));
    }

    @Test
    void aMissingPrimaryModelTurnsDownOnceNoTierAnswers() {
        missPrimary(THRESHOLD, () -> response("secondary"));
        CircuitBreakerMaintenance.get().resetAll();
        failChat(1, permanent(410));

        assertEquals(HealthCheckResponse.Status.DOWN, readiness.call().getStatus());
    }

    @Test
    void aRejectedKeyIsNotCoveredByATierThatAnsweredBefore() {
        missPrimary(THRESHOLD, () -> response("secondary"));
        CircuitBreakerMaintenance.get().resetAll();
        failChat(1, permanent(401));

        assertEquals(HealthCheckResponse.Status.DOWN, readiness.call().getStatus(),
                "a rejected key is never handed on, so the turn failed");
    }

    @Test
    void fewerFailuresThanTheThresholdStayUp() {
        failChat(THRESHOLD - 1, permanent(410));

        HealthCheckResponse response = readiness.call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals(2L, data(response).get("chatPermanentFailures"));
    }

    @Test
    void oneSuccessResetsTheStreak() {
        failChat(THRESHOLD, permanent(401));

        chatGuard.call(() -> response("recovered"), () -> response("fallback"));

        HealthCheckResponse response = readiness.call();
        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals(0L, data(response).get("chatPermanentFailures"));
        assertFalse(data(response).containsKey("chatError"));
    }

    @Test
    void aTransientFailureNeitherCountsNorResetsTheStreak() {
        failChat(THRESHOLD - 1, permanent(404));
        chatGuard.call(() -> {
            throw new RuntimeException("provider blip");
        }, () -> response("fallback"));
        CircuitBreakerMaintenance.get().resetAll();
        failChat(1, permanent(404));

        assertEquals(HealthCheckResponse.Status.DOWN, readiness.call().getStatus(),
                "a transient failure is no evidence the key or the model came back");
    }

    @Test
    void aBadRequestIsAboutTheRequestNotTheProvider() {
        failChat(THRESHOLD, permanent(400));

        HealthCheckResponse response = readiness.call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus(),
                "a 400 (an oversized context, a malformed tool schema) fails one request, not every turn");
        assertEquals(0L, data(response).get("chatPermanentFailures"));
    }

    @Test
    void batchPermanentFailuresAreReportedButNeverFlipTheStatus() {
        WorkloadContext.runAs(WorkloadContext.BATCH, () -> failChat(THRESHOLD, permanent(410)));

        HealthCheckResponse response = readiness.call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus(),
                "a background job must not take the instance out of rotation");
        assertEquals(3L, data(response).get("batchChatPermanentFailures"));
        assertEquals(0L, data(response).get("chatPermanentFailures"));
    }

    @Test
    void consecutivePermanentEmbeddingFailuresAreReportedButNeverFlipTheStatus() {
        for (int i = 0; i < THRESHOLD; i++) {
            assertThrows(AuthenticationException.class, () -> embeddingGuard.call(() -> {
                throw new AuthenticationException(new HttpException(401, "revoked key"));
            }, () -> "fallback-vector"));
        }

        HealthCheckResponse response = readiness.call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus(),
                "a turn goes on without recall, so a dead embedding endpoint costs memory and not the reply");
        assertEquals(3L, data(response).get("embeddingPermanentFailures"));
        assertTrue(String.valueOf(data(response).get("embeddingError")).contains("401"));
    }

    @Test
    void withFallbackDisabledTheChatPathStillFeedsReadiness() {
        ChatModel primary = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                throw permanent(410);
            }
        };
        FallbackChatModel model = new FallbackChatModel(primary, primary, primary, chatGuard, secondaryGuard,
                fallbackDisabled());

        for (int i = 0; i < THRESHOLD; i++) {
            assertThrows(InvalidRequestException.class, () -> model.chat(request()));
        }

        assertEquals(HealthCheckResponse.Status.DOWN, readiness.call().getStatus());
    }

    @Test
    void withFallbackDisabledTheStreamingPathStillFeedsReadiness() {
        StreamingChatModel primary = new StreamingChatModel() {
            @Override
            public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
                handler.onError(permanent(410));
            }
        };
        FallbackStreamingChatModel model = new FallbackStreamingChatModel(primary, primary, primary, chatGuard, secondaryGuard,
                fallbackDisabled());

        for (int i = 0; i < THRESHOLD; i++) {
            AtomicReference<Throwable> error = new AtomicReference<>();
            model.chat(request(), new StreamingChatResponseHandler() {
                @Override
                public void onCompleteResponse(ChatResponse response) {
                }

                @Override
                public void onError(Throwable throwable) {
                    error.set(throwable);
                }
            });
            assertTrue(error.get() instanceof InvalidRequestException,
                    "the caller must still receive the provider's error, got " + error.get());
        }

        assertEquals(HealthCheckResponse.Status.DOWN, readiness.call().getStatus());
    }

    @Test
    void withFallbackDisabledTheEmbeddingPathStillFeedsReadiness() {
        EmbeddingModel primary = new EmbeddingModel() {
            @Override
            public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
                throw new ModelNotFoundException(new HttpException(404, "no such model"));
            }
        };
        FallbackEmbeddingModel model = new FallbackEmbeddingModel(primary, primary, embeddingGuard, fallbackDisabled(),
                Redaction.disabled());

        for (int i = 0; i < THRESHOLD; i++) {
            assertThrows(ModelNotFoundException.class, () -> model.embed("query"));
        }

        HealthCheckResponse response = readiness.call();
        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertTrue(String.valueOf(data(response).get("embeddingError")).contains("404"));
    }

    @Test
    void anOpenEmbeddingCircuitWithNoFallbackLeavesReadinessUp() {
        ModelFallbackConfig.PermanentFailure policy = Mockito.mock(ModelFallbackConfig.PermanentFailure.class);
        Mockito.when(policy.threshold()).thenReturn(THRESHOLD);
        Mockito.when(policy.window()).thenReturn(Duration.ofMinutes(5));
        ModelFallbackConfig config = fallbackDisabled();
        Mockito.when(config.permanentFailure()).thenReturn(policy);
        ModelReadinessCheck withoutFallback = new ModelReadinessCheck(config, workloads, failures);
        CircuitBreakerMaintenance breakers = CircuitBreakerMaintenance.get();
        String breaker = workloads.breakerName(WorkloadGuards.EMBEDDING, WorkloadContext.INTERACTIVE);

        for (int i = 0; i < 50 && breakers.currentState(breaker) != CircuitBreakerState.OPEN; i++) {
            embeddingGuard.call(() -> {
                throw new RuntimeException("provider blip");
            }, () -> "fallback-vector");
        }

        HealthCheckResponse response = withoutFallback.call();
        assertEquals("OPEN", data(response).get("embeddingCircuit"));
        assertEquals(false, data(response).get("fallbackEnabled"));
        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
    }

    private void failChat(int times, RuntimeException failure) {
        for (int i = 0; i < times; i++) {
            assertThrows(failure.getClass(), () -> chatGuard.call(() -> {
                throw failure;
            }, () -> {
                throw new IllegalStateException("no other tier answers");
            }));
        }
    }

    private void missPrimary(int times, Supplier<ChatResponse> nextTier) {
        for (int i = 0; i < times; i++) {
            chatGuard.call(() -> {
                throw permanent(410);
            }, nextTier);
        }
    }

    private static InvalidRequestException permanent(int status) {
        return new InvalidRequestException(new HttpException(status, "provider said " + status));
    }

    private static ModelFallbackConfig fallbackDisabled() {
        ModelFallbackConfig config = Mockito.mock(ModelFallbackConfig.class);
        Mockito.when(config.fallbackEnabled()).thenReturn(false);
        return config;
    }

    private static Map<String, Object> data(HealthCheckResponse response) {
        return response.getData().orElseThrow();
    }

    private static ChatRequest request() {
        return ChatRequest.builder().messages(UserMessage.from("hi")).build();
    }

    private static ChatResponse response(String text) {
        return ChatResponse.builder().aiMessage(AiMessage.from(text)).build();
    }
}
