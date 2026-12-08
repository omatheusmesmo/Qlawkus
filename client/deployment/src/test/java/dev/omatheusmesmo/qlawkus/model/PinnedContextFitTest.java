package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;

/**
 * A turn pinned to the local fallback is fitted to that model's window before it is sent, because Ollama
 * does not refuse a prompt past {@code num_ctx}: it drops the start of it, the instructions and the tools.
 */
class PinnedContextFitTest {

    private final AtomicReference<ChatRequest> sent = new AtomicReference<>();

    @Test
    void aLongToolResultIsCutBeforeTheLocalModelSeesIt() {
        FallbackChatModel model = model(8192);
        ToolExecutionRequest fetch = ToolExecutionRequest.builder().id("p").name("fetchPage").arguments("{}").build();
        ChatRequest request = ChatRequest.builder().messages(SystemMessage.from("You are a crew worker."),
                UserMessage.from("Summarize the page."), AiMessage.from(List.of(fetch)),
                ToolExecutionResultMessage.from(fetch, "w".repeat(80000))).build();

        ModelScope.callAs(ServedTier.FALLBACK, null, () -> model.chat(request));

        String delivered = ((ToolExecutionResultMessage) sent.get().messages().get(3)).text();
        assertTrue(delivered.length() < 30000, String.valueOf(delivered.length()));
        assertTrue(delivered.contains("cut to fit"), delivered.substring(0, 40));
    }

    @Test
    void aTurnThatCannotFitIsRefusedAndNeverReachesTheLocalModel() {
        FallbackChatModel model = model(4096);
        ChatRequest request = ChatRequest.builder()
                .messages(SystemMessage.from("p".repeat(40000)), UserMessage.from("go")).build();

        assertThrows(ContextOverflowException.class,
                () -> ModelScope.callAs(ServedTier.FALLBACK, null, () -> model.chat(request)));
        assertEquals(null, sent.get());
    }

    @Test
    void withoutAWindowOfItsOwnTheFallbackIsMeasuredAgainstTheSizeOllamaLoadsItWith() {
        FallbackChatModel model = model(-1);
        ChatRequest request = ChatRequest.builder()
                .messages(SystemMessage.from("p".repeat(120000)), UserMessage.from("go")).build();

        ContextOverflowException refused = assertThrows(ContextOverflowException.class,
                () -> ModelScope.callAs(ServedTier.FALLBACK, null, () -> model.chat(request)));

        assertEquals(16384, refused.window());
        assertEquals(null, sent.get());
    }

    private FallbackChatModel model(int fallbackWindow) {
        ModelFallbackConfig config = Mockito.mock(ModelFallbackConfig.class);
        ModelFallbackConfig.ContextWindow windows = Mockito.mock(ModelFallbackConfig.ContextWindow.class);
        Mockito.when(config.fallbackEnabled()).thenReturn(true);
        Mockito.when(config.contextWindow()).thenReturn(windows);
        Mockito.when(windows.primary()).thenReturn(OptionalInt.empty());
        Mockito.when(windows.secondary()).thenReturn(OptionalInt.empty());
        Mockito.when(windows.fallback())
                .thenReturn(fallbackWindow > 0 ? OptionalInt.of(fallbackWindow) : OptionalInt.empty());
        ChatModel ollama = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                sent.set(request);
                return ChatResponse.builder().aiMessage(AiMessage.from("done")).build();
            }
        };
        return new FallbackChatModel(ollama, ollama, ollama, null, null, config);
    }
}
