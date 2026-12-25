package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.inject.Inject;

import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import io.smallrye.faulttolerance.api.CircuitBreakerState;

/**
 * Which tier answers a failing primary, decided by policy rather than by the wire: a background workload
 * that the bulkhead rejects reaches no tier at all, and a kind with the secondary disabled goes straight
 * from the primary to Ollama. Scripted models count their calls, so the assertion is on which tier was
 * reached.
 */
@QuarkusTest
class FallbackTierPolicyTest {

    @Inject
    PrimaryChatGuard chatGuard;

    @Inject
    SecondaryChatGuard secondaryGuard;

    @BeforeEach
    void resetBreakers() {
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT);
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_SECONDARY_CHAT);
    }

    @Test
    void aBatchCallRejectedByTheBulkheadReachesNoTier() {
        AtomicInteger secondary = new AtomicInteger();
        AtomicInteger ollama = new AtomicInteger();
        ChatModel primary = scripted(() -> {
            throw new BulkheadException("throttled");
        });
        FallbackChatModel model = new FallbackChatModel(
                primary, counting(secondary, "from-secondary"), counting(ollama, "from-ollama"),
                chatGuard, secondaryGuard, enabled(true));

        assertThrows(BulkheadException.class,
                () -> WorkloadContext.callAs(WorkloadContext.BATCH, () -> model.chat(request())));

        assertEquals(0, secondary.get(), "a rejected background call must not spend the secondary");
        assertEquals(0, ollama.get(), "a rejected background call must not spend the Ollama fallback");
    }

    @Test
    void withTheSecondaryDisabledAFailingPrimaryGoesStraightToOllama() {
        AtomicInteger secondary = new AtomicInteger();
        AtomicInteger ollama = new AtomicInteger();
        ChatModel primary = scripted(() -> {
            throw new RuntimeException("primary is down");
        });
        FallbackChatModel model = new FallbackChatModel(
                primary, counting(secondary, "from-secondary"), counting(ollama, "from-ollama"),
                chatGuard, secondaryGuard, enabled(false));

        assertEquals("from-ollama", model.chat(request()).aiMessage().text());

        assertEquals(0, secondary.get(), "a kind without a same-provider model must never call one");
        assertEquals(1, ollama.get());
    }

    @Test
    void aFailingSecondaryFallsToOllama() {
        AtomicInteger ollama = new AtomicInteger();
        ChatModel primary = scripted(() -> {
            throw new RuntimeException("primary is down");
        });
        ChatModel secondary = scripted(() -> {
            throw new RuntimeException("secondary is down");
        });
        FallbackChatModel model = new FallbackChatModel(
                primary, secondary, counting(ollama, "from-ollama"), chatGuard, secondaryGuard, enabled(true));

        assertEquals("from-ollama", model.chat(request()).aiMessage().text());
        assertEquals(1, ollama.get());
    }

    @Test
    void aTurnPinnedToTheFallbackTierIsAnsweredByTheLocalModelAlone() {
        AtomicInteger primary = new AtomicInteger();
        AtomicInteger secondary = new AtomicInteger();
        AtomicInteger ollama = new AtomicInteger();
        FallbackChatModel model = new FallbackChatModel(
                counting(primary, "from-primary"), counting(secondary, "from-secondary"),
                counting(ollama, "from-ollama"), chatGuard, secondaryGuard, enabled(true));

        String answer = ModelScope.callAs(ServedTier.FALLBACK, null, () -> model.chat(request()).aiMessage().text());

        assertEquals("from-ollama", answer);
        assertEquals(0, primary.get(), "a pinned turn must not reach the default chain");
        assertEquals(0, secondary.get());
    }

    @Test
    void aFailingPrimaryPinnedByATurnIsTheTurnsFailureNotASwitchToTheSecondary() {
        AtomicInteger secondary = new AtomicInteger();
        AtomicInteger ollama = new AtomicInteger();
        ChatModel primary = scripted(() -> {
            throw new RuntimeException("primary is down");
        });
        FallbackChatModel model = new FallbackChatModel(
                primary, counting(secondary, "from-secondary"), counting(ollama, "from-ollama"),
                chatGuard, secondaryGuard, enabled(true));

        assertThrows(RuntimeException.class,
                () -> ModelScope.callAs(ServedTier.PRIMARY, null, () -> model.chat(request())));

        assertEquals(0, secondary.get());
        assertEquals(0, ollama.get());
    }

    @Test
    void aTurnWhoseBudgetIsSpentIsRefusedBeforeAnyModelIsReached() {
        AtomicInteger primary = new AtomicInteger();
        FallbackChatModel model = new FallbackChatModel(
                counting(primary, "from-primary"), counting(new AtomicInteger(), "from-secondary"),
                counting(new AtomicInteger(), "from-ollama"), chatGuard, secondaryGuard, enabled(true));
        ModelScope.Budget spent = new ModelScope.Budget() {
            @Override
            public boolean exhausted() {
                return true;
            }

            @Override
            public void spent(int tokens) {
            }
        };

        assertThrows(ModelScope.BudgetExhausted.class,
                () -> ModelScope.callAs(null, spent, () -> model.chat(request())));

        assertEquals(0, primary.get());
    }

    @Test
    void aTurnPinnedToAnyTierWhoseBudgetIsSpentIsRefusedBeforeReachingThatTier() {
        AtomicInteger primary = new AtomicInteger();
        AtomicInteger secondary = new AtomicInteger();
        AtomicInteger ollama = new AtomicInteger();
        FallbackChatModel model = new FallbackChatModel(
                counting(primary, "from-primary"), counting(secondary, "from-secondary"),
                counting(ollama, "from-ollama"), chatGuard, secondaryGuard, enabled(true));
        ModelScope.Budget spent = new ModelScope.Budget() {
            @Override
            public boolean exhausted() {
                return true;
            }

            @Override
            public void spent(int tokens) {
            }
        };

        for (String tier : new String[] { ServedTier.PRIMARY, ServedTier.SECONDARY, ServedTier.FALLBACK }) {
            assertThrows(ModelScope.BudgetExhausted.class,
                    () -> ModelScope.callAs(tier, spent, () -> model.chat(request())));
        }

        assertEquals(0, primary.get());
        assertEquals(0, secondary.get());
        assertEquals(0, ollama.get());
    }

    @Test
    void aTurnWhoseBudgetExpiresMidAttemptNeitherRetriesNorFallsBack() {
        AtomicInteger primary = new AtomicInteger();
        AtomicInteger secondary = new AtomicInteger();
        AtomicInteger ollama = new AtomicInteger();
        AtomicBoolean exhausted = new AtomicBoolean();
        ChatModel primaryModel = scripted(() -> {
            primary.incrementAndGet();
            exhausted.set(true);
            throw new RuntimeException("transient failure");
        });
        FallbackChatModel model = new FallbackChatModel(
                primaryModel, counting(secondary, "from-secondary"), counting(ollama, "from-ollama"),
                chatGuard, secondaryGuard, enabled(true));
        ModelScope.Budget budget = new ModelScope.Budget() {
            @Override
            public boolean exhausted() {
                return exhausted.get();
            }

            @Override
            public void spent(int tokens) {
            }
        };

        assertThrows(ModelScope.BudgetExhausted.class,
                () -> ModelScope.callAs(null, budget, () -> model.chat(request())));

        assertEquals(1, primary.get());
        assertEquals(0, secondary.get());
        assertEquals(0, ollama.get());
        assertEquals(CircuitBreakerState.CLOSED,
                CircuitBreakerMaintenance.get().currentState(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT));
    }

    @Test
    void theTokensOfEachAnswerAreReportedToTheTurnsBudget() {
        AtomicInteger reported = new AtomicInteger();
        ChatModel primary = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                return ChatResponse.builder().aiMessage(AiMessage.from("ok"))
                        .tokenUsage(new TokenUsage(30, 12)).build();
            }
        };
        ModelScope.Budget tally = new ModelScope.Budget() {
            @Override
            public boolean exhausted() {
                return false;
            }

            @Override
            public void spent(int tokens) {
                reported.addAndGet(tokens);
            }
        };
        FallbackChatModel model = new FallbackChatModel(
                primary, counting(new AtomicInteger(), "from-secondary"),
                counting(new AtomicInteger(), "from-ollama"), chatGuard, secondaryGuard, enabled(true));

        ModelScope.callAs(null, tally, () -> model.chat(request()));

        assertEquals(42, reported.get());
    }

    private static ModelFallbackConfig enabled(boolean secondaryEnabled) {
        ModelFallbackConfig config = Mockito.mock(ModelFallbackConfig.class);
        Mockito.when(config.fallbackEnabled()).thenReturn(true);
        Mockito.when(config.secondaryEnabled()).thenReturn(secondaryEnabled);
        return config;
    }

    private static ChatModel counting(AtomicInteger calls, String text) {
        return new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                calls.incrementAndGet();
                return response(text);
            }
        };
    }

    private static ChatModel scripted(Runnable behaviour) {
        return new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                behaviour.run();
                return response("unreachable");
            }
        };
    }

    private static ChatResponse response(String text) {
        return ChatResponse.builder().aiMessage(AiMessage.from(text)).build();
    }

    private static ChatRequest request() {
        return ChatRequest.builder().messages(UserMessage.from("hi")).build();
    }
}
