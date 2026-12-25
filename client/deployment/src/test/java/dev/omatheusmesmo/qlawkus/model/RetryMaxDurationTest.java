package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;

/**
 * {@code qlawkus.model.retry-max-duration} is the retry budget of one call on one tier: once the attempts
 * and the waits between them have used it, the guard stops retrying and falls back.
 */
@QuarkusTest
@TestProfile(RetryMaxDurationTest.ShortBudget.class)
class RetryMaxDurationTest {

    public static class ShortBudget implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.model.retry-max-duration", "300ms",
                    "qlawkus.model.retry-initial-delay", "10ms",
                    "qlawkus.model.retry-max-delay", "20ms");
        }
    }

    @Inject
    PrimaryChatGuard guard;

    @BeforeEach
    void resetCircuit() {
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT);
    }

    @Test
    void aCallThatUsesUpTheBudgetIsNotRetriedAgain() {
        AtomicInteger attempts = new AtomicInteger();

        ChatResponse response = guard.call(
                () -> {
                    attempts.incrementAndGet();
                    sleep(400);
                    throw new IllegalStateException("slow failure");
                },
                () -> ChatResponse.builder().aiMessage(AiMessage.from("fallback")).build());

        assertEquals("fallback", response.aiMessage().text());
        assertEquals(1, attempts.get(), "the first attempt alone outlasts the 300ms budget");
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
