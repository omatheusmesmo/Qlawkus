package dev.omatheusmesmo.qlawkus.redaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Constructor;
import java.lang.reflect.Parameter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.CompactionSummaryChatModel;
import dev.omatheusmesmo.qlawkus.model.FallbackChatModel;
import dev.omatheusmesmo.qlawkus.model.FallbackStreamingChatModel;
import dev.omatheusmesmo.qlawkus.model.ModelTier;
import dev.omatheusmesmo.qlawkus.usage.SpendGate;
import dev.omatheusmesmo.qlawkus.usage.SpendLimitReachedException;
import dev.omatheusmesmo.qlawkus.usage.UsageOrigin;
import dev.omatheusmesmo.qlawkus.usage.UsageRecorder;

/**
 * Pins the order every model call already follows: the usage origin, then the spending limit, then redaction, then the
 * provider, then the usage record, on a tier the fallback chain reaches only through {@code @ModelTier}.
 */
class ModelCallOrderTest {

    private static final String CARD = "4111111111111111";
    private static final ChatRequest REQUEST = ChatRequest.builder()
            .messages(UserMessage.from("pay with " + CARD))
            .build();
    private static final ChatResponse ANSWER = ChatResponse.builder().aiMessage(AiMessage.from("ok")).build();

    @Test
    void aCallPassesTheSpendingLimitThenRedactionThenTheUsageRecord() {
        List<String> order = new ArrayList<>();
        SpendGate spending = mock(SpendGate.class);
        doAnswer(call -> {
            order.add("spend");
            return null;
        }).when(spending).admit(any());
        UsageRecorder usage = mock(UsageRecorder.class);
        when(usage.origin()).thenAnswer(call -> {
            order.add("usage-origin");
            return UsageOrigin.CHAT;
        });
        doAnswer(call -> {
            order.add("usage");
            return null;
        }).when(usage).answered(any(), any(), any());
        Redaction redaction = new Redaction(true, List.of(Detectors.CARD), Duration.ofSeconds(5), true,
                AgentMeters.disabled()) {
            @Override
            HiddenRequest hide(ChatRequest request) {
                order.add("redact");
                return super.hide(request);
            }
        };
        ChatModel provider = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                order.add("provider");
                assertTrue(request.messages().getFirst().toString().contains("[CARD_"),
                        request.messages().getFirst().toString());
                return ANSWER;
            }
        };

        new TierChatModel("primary", provider, redaction, usage, spending).chat(REQUEST);

        assertEquals(List.of("usage-origin", "spend", "redact", "provider", "usage"), order);
    }

    @Test
    void aReachedSpendingLimitNeverReachesRedactionOrTheProvider() {
        List<String> order = new ArrayList<>();
        SpendGate spending = mock(SpendGate.class);
        doThrow(new SpendLimitReachedException("limit")).when(spending).admit(any());
        UsageRecorder usage = mock(UsageRecorder.class);
        when(usage.origin()).thenReturn(UsageOrigin.CHAT);
        ChatModel provider = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                order.add("provider");
                return ANSWER;
            }
        };
        Redaction redaction = new Redaction(true, List.of(Detectors.CARD), Duration.ofSeconds(5), true,
                AgentMeters.disabled()) {
            @Override
            HiddenRequest hide(ChatRequest request) {
                order.add("redact");
                return super.hide(request);
            }
        };

        assertThrows(SpendLimitReachedException.class,
                () -> new TierChatModel("primary", provider, redaction, usage, spending).chat(REQUEST));

        assertEquals(List.of(), order);
    }

    @Test
    void theFallbackChainTakesTheWrappedTiers() {
        assertWrapped(FallbackChatModel.class);
        assertWrapped(FallbackStreamingChatModel.class);
        assertWrapped(CompactionSummaryChatModel.class);
    }

    private static void assertWrapped(Class<?> type) {
        Constructor<?> constructor = type.getDeclaredConstructors()[0];
        for (Parameter parameter : constructor.getParameters()) {
            if (ChatModel.class.equals(parameter.getType()) || StreamingChatModel.class.equals(parameter.getType())) {
                assertTrue(parameter.isAnnotationPresent(ModelTier.class),
                        type.getSimpleName() + " takes a bare model: " + parameter);
            }
        }
    }
}
