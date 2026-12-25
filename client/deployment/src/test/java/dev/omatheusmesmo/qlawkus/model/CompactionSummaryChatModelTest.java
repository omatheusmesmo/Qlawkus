package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkiverse.langchain4j.ModelName;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;

@QuarkusTest
class CompactionSummaryChatModelTest {

    @Inject
    PrimaryChatGuard guard;

    @Inject
    WorkloadGuards workloads;

    @Inject
    SecretRedactor redactor;

    @Inject
    @Any
    Instance<ChatModel> chatModels;

    @BeforeEach
    void resetBreakers() {
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT);
        CircuitBreakerMaintenance.get().reset(workloads.breakerName(WorkloadGuards.CHAT, WorkloadContext.BATCH));
    }

    @Test
    void dedicatedCompactionSummaryBeanIsResolvableByModelName() {
        Instance<ChatModel> selected = chatModels.select(ModelName.Literal.of(CompactionSummaryChatModel.MODEL_NAME));
        assertTrue(selected.isResolvable());
        assertTrue(selected.get() instanceof CompactionSummaryChatModel);
    }

    @Test
    void secondaryEnabledRoutesToSecondaryUnderBatchWorkloadAndRedactsSecrets() {
        AtomicInteger secondaryCalls = new AtomicInteger();
        AtomicInteger fallbackCalls = new AtomicInteger();
        AtomicReference<String> seenWorkload = new AtomicReference<>();

        ChatModel secondary = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                secondaryCalls.incrementAndGet();
                seenWorkload.set(WorkloadContext.current());
                String syntheticToken = "ghp_" + "a1b2c3d4e5f6".repeat(3) + "7890";
                return ChatResponse.builder()
                        .aiMessage(AiMessage.from("Summary leaked " + syntheticToken))
                        .build();
            }
        };
        ChatModel fallback = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                fallbackCalls.incrementAndGet();
                return ChatResponse.builder().aiMessage(AiMessage.from("fallback")).build();
            }
        };

        CompactionSummaryChatModel model = new CompactionSummaryChatModel(
                secondary, fallback, guard, config(true, true), redactor);

        ChatResponse response = model.chat(ChatRequest.builder().messages(UserMessage.from("summarize")).build());
        assertEquals(1, secondaryCalls.get());
        assertEquals(0, fallbackCalls.get());
        assertEquals(WorkloadContext.BATCH, seenWorkload.get());
        assertEquals("Summary leaked [redacted]", response.aiMessage().text());
    }

    @Test
    void secondaryFailureFallsBackToOllama() {
        AtomicInteger secondaryCalls = new AtomicInteger();
        AtomicInteger fallbackCalls = new AtomicInteger();
        AtomicReference<String> seenWorkload = new AtomicReference<>();

        ChatModel failingSecondary = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                secondaryCalls.incrementAndGet();
                throw new RuntimeException("secondary unavailable");
            }
        };
        ChatModel fallback = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                fallbackCalls.incrementAndGet();
                seenWorkload.set(WorkloadContext.current());
                return ChatResponse.builder()
                        .aiMessage(AiMessage.from("Fallback summary shell-secret-value-0123456789"))
                        .build();
            }
        };

        CompactionSummaryChatModel withSecondary = new CompactionSummaryChatModel(
                failingSecondary, fallback, guard, config(true, true), redactor);
        ChatResponse fallbackResponse = withSecondary.chat(
                ChatRequest.builder().messages(UserMessage.from("summarize")).build());
        assertEquals("Fallback summary [redacted]", fallbackResponse.aiMessage().text());
        assertTrue(secondaryCalls.get() >= 1);
        assertEquals(1, fallbackCalls.get());
        assertEquals(WorkloadContext.BATCH, seenWorkload.get());
    }

    @Test
    void disabledSecondaryUsesOllamaDirectly() {
        AtomicInteger secondaryCalls = new AtomicInteger();
        AtomicInteger fallbackCalls = new AtomicInteger();
        AtomicReference<String> seenWorkload = new AtomicReference<>();

        ChatModel failingSecondary = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                secondaryCalls.incrementAndGet();
                throw new RuntimeException("secondary unavailable");
            }
        };
        ChatModel fallback = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                fallbackCalls.incrementAndGet();
                seenWorkload.set(WorkloadContext.current());
                return ChatResponse.builder()
                        .aiMessage(AiMessage.from("Fallback summary shell-secret-value-0123456789"))
                        .build();
            }
        };

        CompactionSummaryChatModel withoutSecondary = new CompactionSummaryChatModel(
                failingSecondary, fallback, guard, config(false, true), redactor);
        ChatResponse directFallback = withoutSecondary.chat(
                ChatRequest.builder().messages(UserMessage.from("summarize")).build());
        assertEquals("Fallback summary [redacted]", directFallback.aiMessage().text());
        assertEquals(0, secondaryCalls.get());
        assertEquals(1, fallbackCalls.get());
        assertEquals(WorkloadContext.BATCH, seenWorkload.get());
    }

    @Test
    void failurePropagatesWhenSummarizerTierFails() {
        ChatModel failingFallback = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                throw new RuntimeException("ollama unreachable");
            }
        };

        CompactionSummaryChatModel model = new CompactionSummaryChatModel(
                failingFallback, failingFallback, guard, config(false, true), redactor);

        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> model.chat(ChatRequest.builder().messages(UserMessage.from("summarize")).build()));
        assertFalse(thrown.getMessage().isBlank());
    }

    private static ModelFallbackConfig config(boolean secondaryEnabled, boolean fallbackEnabled) {
        ModelFallbackConfig config = Mockito.mock(ModelFallbackConfig.class);
        ModelFallbackConfig.ContextWindow windows = Mockito.mock(ModelFallbackConfig.ContextWindow.class);
        Mockito.when(windows.primary()).thenReturn(OptionalInt.empty());
        Mockito.when(windows.secondary()).thenReturn(OptionalInt.empty());
        Mockito.when(windows.fallback()).thenReturn(OptionalInt.empty());
        Mockito.when(config.contextWindow()).thenReturn(windows);
        Mockito.when(config.secondaryEnabled()).thenReturn(secondaryEnabled);
        Mockito.when(config.fallbackEnabled()).thenReturn(fallbackEnabled);
        return config;
    }
}
