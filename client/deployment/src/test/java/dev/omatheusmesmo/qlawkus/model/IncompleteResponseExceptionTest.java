package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.output.FinishReason;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import io.smallrye.faulttolerance.api.CircuitBreakerState;

@QuarkusTest
class IncompleteResponseExceptionTest {

    private static final ChatRequest REQUEST = ChatRequest.builder().messages(UserMessage.from("hi")).build();

    @Inject
    PrimaryChatGuard primaryGuard;

    @Inject
    SecondaryChatGuard secondaryGuard;

    @Inject
    ModelFallbackConfig config;

    @BeforeEach
    void resetCircuit() {
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT);
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_SECONDARY_CHAT);
    }

    @ParameterizedTest
    @EnumSource(value = FinishReason.class, names = { "LENGTH", "CONTENT_FILTER", "OTHER" })
    void blockingBlankAnswerIsATypedFailureWithNoRetryAndNoFallback(FinishReason reason) {
        AtomicInteger primaryCalls = new AtomicInteger();
        AtomicInteger fallbackCalls = new AtomicInteger();
        ChatResponse blank = ChatResponse.builder().aiMessage(AiMessage.from("   ")).finishReason(reason).build();
        FallbackChatModel model = blockingModel(primaryCalls, fallbackCalls, blank);

        IncompleteResponseException failure = assertThrows(IncompleteResponseException.class, () -> model.chat(REQUEST));

        assertEquals(reason, failure.finishReason());
        assertEquals(1, primaryCalls.get());
        assertEquals(0, fallbackCalls.get());
        assertEquals(CircuitBreakerState.CLOSED,
                CircuitBreakerMaintenance.get().currentState(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT));
        Optional<String> reply = ModelProblems.ownerReply("test-conv", failure);
        assertTrue(reply.isPresent());
        assertEquals(failure.getMessage(), reply.get());
    }

    @ParameterizedTest
    @EnumSource(value = FinishReason.class, names = { "LENGTH", "CONTENT_FILTER", "OTHER" })
    void streamedBlankAnswerIsATypedFailureWithNoRetryAndNoFallback(FinishReason reason) {
        AtomicInteger primaryCalls = new AtomicInteger();
        AtomicInteger fallbackCalls = new AtomicInteger();
        ChatResponse blank = ChatResponse.builder().aiMessage(AiMessage.from("")).finishReason(reason).build();
        FallbackStreamingChatModel model = streamingModel(primaryCalls, fallbackCalls, null, blank);
        AtomicReference<Throwable> seen = new AtomicReference<>();

        model.chat(REQUEST, capturing(seen, new AtomicReference<>()));

        IncompleteResponseException failure = IncompleteResponseException.in(seen.get()).orElseThrow();
        assertEquals(reason, failure.finishReason());
        assertEquals(1, primaryCalls.get());
        assertEquals(0, fallbackCalls.get());
        assertEquals(CircuitBreakerState.CLOSED,
                CircuitBreakerMaintenance.get().currentState(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT));
        assertTrue(ModelProblems.ownerReply("test-conv", failure).isPresent());
    }

    @Test
    void streamedWhitespacePartialBeforeLengthStillFailsWithoutRetry() {
        AtomicInteger primaryCalls = new AtomicInteger();
        AtomicInteger fallbackCalls = new AtomicInteger();
        ChatResponse blank = ChatResponse.builder().aiMessage(AiMessage.from(" ")).finishReason(FinishReason.LENGTH)
                .build();
        FallbackStreamingChatModel model = streamingModel(primaryCalls, fallbackCalls, "   ", blank);
        AtomicReference<Throwable> seen = new AtomicReference<>();

        model.chat(REQUEST, capturing(seen, new AtomicReference<>()));

        assertEquals(FinishReason.LENGTH, IncompleteResponseException.in(seen.get()).orElseThrow().finishReason());
        assertEquals(1, primaryCalls.get());
        assertEquals(0, fallbackCalls.get());
    }

    @Test
    void streamedNonBlankPartialBeforeBlankLengthIsStillDelivered() {
        AtomicInteger primaryCalls = new AtomicInteger();
        AtomicInteger fallbackCalls = new AtomicInteger();
        ChatResponse blank = ChatResponse.builder().aiMessage(AiMessage.from("")).finishReason(FinishReason.LENGTH)
                .build();
        FallbackStreamingChatModel model = streamingModel(primaryCalls, fallbackCalls, "partial reply", blank);
        AtomicReference<Throwable> error = new AtomicReference<>();
        AtomicReference<ChatResponse> completed = new AtomicReference<>();

        model.chat(REQUEST, capturing(error, completed));

        assertSame(blank, completed.get());
        assertNull(error.get());
    }

    @Test
    void answerWithTextCutByLengthIsStillDelivered() {
        ChatResponse cut = ChatResponse.builder().aiMessage(AiMessage.from("partial answer"))
                .finishReason(FinishReason.LENGTH).build();
        assertSame(cut, IncompleteResponseException.check(cut));
    }

    @ParameterizedTest
    @EnumSource(value = FinishReason.class, names = { "LENGTH", "CONTENT_FILTER", "OTHER" })
    void toolCallIsNotABlankAnswer(FinishReason reason) {
        AiMessage call = AiMessage.from(ToolExecutionRequest.builder().id("1").name("lookup").arguments("{}").build());
        ChatResponse response = ChatResponse.builder().aiMessage(call).finishReason(reason).build();
        assertSame(response, IncompleteResponseException.check(response));
    }

    @ParameterizedTest
    @EnumSource(value = FinishReason.class, names = { "STOP", "TOOL_EXECUTION" })
    void blankAnswerForStopOrToolExecutionIsLeftAlone(FinishReason reason) {
        ChatResponse response = ChatResponse.builder().aiMessage(AiMessage.from("")).finishReason(reason).build();
        assertSame(response, IncompleteResponseException.check(response));
    }

    @Test
    void blankAnswerWithoutFinishReasonIsLeftAlone() {
        ChatResponse response = ChatResponse.builder().aiMessage(AiMessage.from("")).build();
        assertSame(response, IncompleteResponseException.check(response));
    }

    private FallbackChatModel blockingModel(AtomicInteger primaryCalls, AtomicInteger fallbackCalls,
            ChatResponse answer) {
        ChatModel primary = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                primaryCalls.incrementAndGet();
                return answer;
            }
        };
        ChatModel fallback = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                fallbackCalls.incrementAndGet();
                return ChatResponse.builder().aiMessage(AiMessage.from("fallback")).build();
            }
        };
        return new FallbackChatModel(primary, fallback, fallback, primaryGuard, secondaryGuard, config);
    }

    private FallbackStreamingChatModel streamingModel(AtomicInteger primaryCalls, AtomicInteger fallbackCalls,
            String partial, ChatResponse answer) {
        StreamingChatModel primary = new StreamingChatModel() {
            @Override
            public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
                primaryCalls.incrementAndGet();
                if (partial != null) {
                    handler.onPartialResponse(partial);
                }
                handler.onCompleteResponse(answer);
            }
        };
        StreamingChatModel fallback = new StreamingChatModel() {
            @Override
            public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
                fallbackCalls.incrementAndGet();
                handler.onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from("fallback")).build());
            }
        };
        return new FallbackStreamingChatModel(primary, fallback, fallback, primaryGuard, secondaryGuard, config);
    }

    private static StreamingChatResponseHandler capturing(AtomicReference<Throwable> error,
            AtomicReference<ChatResponse> completed) {
        return new StreamingChatResponseHandler() {
            @Override
            public void onPartialResponse(String partial) {
            }

            @Override
            public void onCompleteResponse(ChatResponse response) {
                completed.set(response);
            }

            @Override
            public void onError(Throwable failure) {
                error.set(failure);
            }
        };
    }
}
