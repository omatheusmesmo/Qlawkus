package dev.omatheusmesmo.qlawkus.model;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.exception.NonRetriableException;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.omatheusmesmo.qlawkus.logging.CapturedLogs;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import io.smallrye.faulttolerance.api.CircuitBreakerState;
import jakarta.inject.Inject;
import jakarta.ws.rs.ProcessingException;
import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.LogRecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the retry + circuit breaker + fallback pipeline directly against plain suppliers, without
 * a real {@code ChatModel} or network stub - the policy under test lives entirely in this class, and
 * {@link FallbackChatModel}/{@link FallbackStreamingChatModel} are thin callers of it.
 *
 * <p>{@link PrimaryChatGuard} is {@code @ApplicationScoped} and {@code @Startup}: one instance, one
 * registered circuit breaker, shared by every test method in this class (and by any other test class
 * that boots the same app). The breaker is reset before each test so failures from one test cannot
 * leave the next one starting HALF_OPEN or OPEN.
 */
@QuarkusTest
class PrimaryChatGuardTest {

    @Inject
    PrimaryChatGuard guard;

    @Inject
    SecondaryChatGuard secondaryGuard;

    @Inject
    EmbeddingGuard embeddingGuard;

    @Inject
    WorkloadGuards workloads;

    @BeforeEach
    void resetCircuit() {
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT);
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_SECONDARY_CHAT);
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_EMBEDDING);
    }

    @Test
    void aFullBatchSlotCannotTripTheChatBreaker() {
        WorkloadContext.runAs(WorkloadContext.BATCH, () -> {
            assertLocalRejections(WorkloadGuards.CHAT, primary -> guard.call(primary, () -> response("fallback")));
        });
    }

    @Test
    void aFullBatchSlotCannotTripTheEmbeddingBreaker() {
        WorkloadContext.runAs(WorkloadContext.BATCH, () -> {
            assertLocalRejections(WorkloadGuards.EMBEDDING,
                    primary -> embeddingGuard.call(primary, () -> response("fallback")));
        });
    }

    private void assertLocalRejections(String surface, Function<Supplier<ChatResponse>, ChatResponse> call) {
        String breaker = workloads.breakerName(surface, WorkloadContext.BATCH);
        CircuitBreakerMaintenance.get().reset(breaker);
        var entered = new CompletableFuture<Void>();
        var release = new CompletableFuture<Void>();
        var holder = CompletableFuture.runAsync(() -> WorkloadContext.runAs(WorkloadContext.BATCH, () ->
                call.apply(() -> {
                    entered.complete(null);
                    release.join();
                    return response("primary");
                })), Thread::startVirtualThread);
        try {
            entered.orTimeout(5, java.util.concurrent.TimeUnit.SECONDS).join();
            for (int i = 0; i < 4; i++) {
                assertThrows(BulkheadException.class, () -> call.apply(() -> response("unexpected")));
            }
            assertEquals(CircuitBreakerState.CLOSED, CircuitBreakerMaintenance.get().currentState(breaker));
            release.complete(null);
            holder.join();
            assertEquals("primary", text(call.apply(() -> response("primary"))));
        } finally {
            release.complete(null);
            holder.join();
            CircuitBreakerMaintenance.get().reset(breaker);
        }
    }

    @Test
    void primarySucceedsOnFirstAttemptAndFallbackIsNeverConsulted() {
        AtomicInteger fallbackCalls = new AtomicInteger();

        ChatResponse response = guard.call(
                () -> response("primary"),
                () -> {
                    fallbackCalls.incrementAndGet();
                    return response("fallback");
                });

        assertEquals("primary", text(response));
        assertEquals(0, fallbackCalls.get());
    }

    @Test
    void primarySucceedsAfterOneRetry() {
        AtomicInteger attempts = new AtomicInteger();

        ChatResponse response = guard.call(
                () -> {
                    if (attempts.getAndIncrement() == 0) {
                        throw new RuntimeException("transient blip");
                    }
                    return response("primary");
                },
                () -> response("fallback"));

        assertEquals("primary", text(response));
        assertEquals(2, attempts.get(), "must have retried exactly once before succeeding");
    }

    @Test
    void retriesExhaustedFallsBackToOllama() {
        AtomicInteger primaryAttempts = new AtomicInteger();

        ChatResponse response = guard.call(
                () -> {
                    primaryAttempts.incrementAndGet();
                    throw new RuntimeException("primary is down");
                },
                () -> response("fallback"));

        assertEquals("fallback", text(response));
        assertEquals(3, primaryAttempts.get(), "1 initial attempt + 2 retries, per the test-profile config");
    }

    @Test
    void aPrimaryFailureThatFallsBackNamesItsCauseAndTheTierThatAnswers() {
        try (CapturedLogs logs = new CapturedLogs()) {
            ChatResponse response = guard.call(
                    () -> {
                        throw new RuntimeException("primary is down");
                    },
                    () -> response("fallback"));

            assertEquals("fallback", text(response));
            assertEquals("Primary chat model failed: RuntimeException. Answering with the fallback tier.",
                    warningContaining(logs, "Primary chat model failed"));
        }
    }

    @Test
    void aTimeoutIsNotRetriedAndTheWarningNamesTheTimeoutAndTheAction() {
        AtomicInteger primaryAttempts = new AtomicInteger();

        try (CapturedLogs logs = new CapturedLogs()) {
            ChatResponse response = guard.call(
                    () -> {
                        primaryAttempts.incrementAndGet();
                        throw new ProcessingException(new TimeoutException("no answer"));
                    },
                    () -> response("fallback"));

            assertEquals("fallback", text(response));
            assertEquals(1, primaryAttempts.get(), "the endpoint already held the call for the whole timeout");
            assertEquals("Primary chat model failed: The model did not answer within its timeout. "
                    + "Raise LLM_TIMEOUT for the primary model or LLM_SECONDARY_TIMEOUT for the secondary one, or choose a faster model. "
                    + "Answering with the fallback tier.", warningContaining(logs, "Primary chat model failed"));
        }
    }

    @Test
    void aSecondaryThatTimesOutIsNotRetriedBeforeOllamaAnswers() {
        AtomicInteger secondaryAttempts = new AtomicInteger();

        ChatResponse response = secondaryGuard.call(
                () -> {
                    secondaryAttempts.incrementAndGet();
                    throw new ProcessingException(new TimeoutException("no answer"));
                },
                () -> response("ollama"));

        assertEquals("ollama", text(response));
        assertEquals(1, secondaryAttempts.get());
    }

    @Test
    void anEmbeddingThatTimesOutIsNotRetriedBeforeTheFallbackAnswers() {
        AtomicInteger embeddingAttempts = new AtomicInteger();

        String vector = embeddingGuard.call(
                () -> {
                    embeddingAttempts.incrementAndGet();
                    throw new ProcessingException(new TimeoutException("no answer"));
                },
                () -> "fallback-vector");

        assertEquals("fallback-vector", vector);
        assertEquals(1, embeddingAttempts.get());
    }

    @Test
    void aRefusedConnectionIsStillRetriedAsOftenAsConfigured() {
        AtomicInteger primaryAttempts = new AtomicInteger();

        guard.call(
                () -> {
                    primaryAttempts.incrementAndGet();
                    throw new ProcessingException(new ConnectException("refused"));
                },
                () -> response("fallback"));

        assertEquals(3, primaryAttempts.get(), "1 initial attempt + 2 retries, per the test-profile config");
    }

    @Test
    void timeoutsStillOpenTheCircuitSoTheNextCallSkipsThePrimary() {
        AtomicInteger primaryAttempts = new AtomicInteger();
        Supplier<ChatResponse> silent = () -> {
            primaryAttempts.incrementAndGet();
            throw new ProcessingException(new TimeoutException("no answer"));
        };

        for (int call = 0; call < 3; call++) {
            guard.call(silent, () -> response("fallback"));
        }

        assertEquals(CircuitBreakerState.OPEN,
                CircuitBreakerMaintenance.get().currentState(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT));
        assertEquals(3, primaryAttempts.get());

        guard.call(silent, () -> response("fallback"));

        assertEquals(3, primaryAttempts.get(), "an open circuit goes straight to the next tier");
    }

    @Test
    void aRejectedKeyOnTheFallbackPathNamesTheStatusAndTheKeyToCheck() {
        try (CapturedLogs logs = new CapturedLogs()) {
            guard.call(
                    () -> {
                        throw new HttpException(401, "Unauthorized");
                    },
                    () -> response("fallback"));

            assertEquals("Primary chat model failed: HttpException, HTTP 401. Check LLM_API_KEY. "
                    + "Answering with the fallback tier.", warningContaining(logs, "Primary chat model failed"));
        }
    }

    @Test
    void aPrimaryFailureWithNoFallbackNamesTheActionToKeepAnswering() {
        try (CapturedLogs logs = new CapturedLogs()) {
            assertThrows(HttpException.class, () -> guard.callPrimaryOnly(() -> {
                throw new HttpException(401, "Unauthorized");
            }));

            assertEquals("Primary chat model failed: HttpException, HTTP 401. Check LLM_API_KEY. "
                    + "No fallback is configured. Configure a secondary model to keep answering.",
                    warningContaining(logs, "Primary chat model failed"));
        }
    }

    private static String warningContaining(CapturedLogs logs, String fragment) {
        return logs.warnings().stream()
                .map(LogRecord::getMessage)
                .filter(message -> message != null && message.contains(fragment))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no warning containing " + fragment + ": " + logs.warnings()));
    }

    @Test
    void nonRetryableExceptionSkipsBothRetryAndFallback() {
        AtomicInteger primaryAttempts = new AtomicInteger();
        AtomicInteger fallbackCalls = new AtomicInteger();
        NonRetriableException authError = new NonRetriableException("bad api key");

        NonRetriableException thrown = assertThrows(NonRetriableException.class, () -> guard.call(
                () -> {
                    primaryAttempts.incrementAndGet();
                    throw authError;
                },
                () -> {
                    fallbackCalls.incrementAndGet();
                    return response("fallback");
                }));

        assertSame(authError, thrown, "the original exception must propagate unwrapped");
        assertEquals(1, primaryAttempts.get(), "an auth/config error must not be retried");
        assertEquals(0, fallbackCalls.get(), "an auth/config error must not be masked by a silent fallback");
    }

    @Test
    void aModelTheProviderNoLongerServesGoesToTheNextTierWithoutARetry() {
        AtomicInteger primaryAttempts = new AtomicInteger();

        try (CapturedLogs logs = new CapturedLogs()) {
            ChatResponse response = guard.call(() -> {
                primaryAttempts.incrementAndGet();
                throw missingModel();
            }, () -> response("fallback"));

            assertEquals("fallback", text(response));
            assertEquals(1, primaryAttempts.get(), "asking again for a model that is gone cannot help");
            String warning = warningContaining(logs, "Primary chat model failed");
            assertTrue(warning.contains("HTTP 404"), warning);
            assertTrue(warning.contains(ModelProblems.MODEL_ACTION), warning);
        }
    }

    @Test
    void aMissingModelOpensTheCircuitSoLaterTurnsSkipIt() {
        for (int i = 0; i < 3; i++) {
            guard.call(() -> {
                throw missingModel();
            }, () -> response("fallback"));
        }

        assertEquals(CircuitBreakerState.OPEN,
                CircuitBreakerMaintenance.get().currentState(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT));
    }

    @Test
    void whenNoTierAnswersTheOwnerSeesWhyThePrimaryRefused() {
        ModelNotFoundException refusal = missingModel();
        IllegalStateException unreachable = new IllegalStateException("local model unreachable");

        ModelNotFoundException thrown = assertThrows(ModelNotFoundException.class, () -> guard.call(() -> {
            throw refusal;
        }, () -> {
            throw unreachable;
        }));

        assertSame(refusal, thrown);
        assertSame(unreachable, thrown.getSuppressed()[0]);
    }

    @Test
    void aRejectedKeyIsNotHandedOn() {
        AtomicInteger fallbackCalls = new AtomicInteger();

        assertThrows(AuthenticationException.class, () -> guard.call(() -> {
            throw new AuthenticationException(new HttpException(401, "revoked key"));
        }, () -> {
            fallbackCalls.incrementAndGet();
            return response("fallback");
        }));

        assertEquals(0, fallbackCalls.get(), "the secondary uses the same key");
    }

    private static ModelNotFoundException missingModel() {
        return new ModelNotFoundException(new HttpException(404, "no such model"));
    }

    @Test
    void openCircuitShortCircuitsStraightToFallbackWithoutCallingPrimaryAgain() {
        AtomicInteger primaryAttempts = new AtomicInteger();
        Supplier<ChatResponse> failingPrimary = () -> {
            primaryAttempts.incrementAndGet();
            throw new RuntimeException("primary is down");
        };

        // One fully-retried call already contributes 3 failed attempts (1 + 2 retries) to the
        // window, which is exactly the configured requestVolumeThreshold - this call trips it.
        guard.call(failingPrimary, () -> response("fallback"));
        assertEquals(CircuitBreakerState.OPEN,
                CircuitBreakerMaintenance.get().currentState(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT));

        int attemptsBeforeSecondCall = primaryAttempts.get();
        ChatResponse response = guard.call(failingPrimary, () -> response("fallback"));

        assertEquals("fallback", text(response));
        assertEquals(attemptsBeforeSecondCall, primaryAttempts.get(),
                "an open circuit must reject the call before it ever reaches the primary supplier");
    }

    private static ChatResponse response(String text) {
        return ChatResponse.builder()
                .aiMessage(AiMessage.from(text))
                .build();
    }

    private static String text(ChatResponse response) {
        return response.aiMessage().text();
    }
}
