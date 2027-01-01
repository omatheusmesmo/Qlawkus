package dev.omatheusmesmo.qlawkus.redaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.omatheusmesmo.qlawkus.model.TierSource;
import dev.omatheusmesmo.qlawkus.usage.SpendGate;
import dev.omatheusmesmo.qlawkus.usage.UsageRecorder;

/** Off is the default, and nothing of the redaction may then stand between the agent and the provider. */
class RedactionOffTest {

    private static final String CARD = "4111111111111111";

    private final Redaction off = Redaction.disabled();
    private final UsageRecorder usage = mock(UsageRecorder.class);
    private final SpendGate spending = mock(SpendGate.class);

    @Test
    void theTiersAreTheCountedProviderModels() {
        ChatModel chat = new ChatModel() {
        };
        StreamingChatModel streaming = new StreamingChatModel() {
        };

        ModelTiers wrapping = new ModelTiers(off, usage, spending, new FixedSource(chat, streaming));
        assertEquals(new TierChatModel("primary", chat, off, usage, spending), wrapping.primary());
        assertEquals(new TierChatModel("secondary", chat, off, usage, spending), wrapping.secondary());
        assertEquals(new TierChatModel("fallback", chat, off, usage, spending), wrapping.fallback());
        assertEquals(new TierStreamingChatModel("primary", streaming, off, usage, spending),
                wrapping.streamingPrimary());
        assertEquals(new TierStreamingChatModel("secondary", streaming, off, usage, spending),
                wrapping.streamingSecondary());
        assertEquals(new TierStreamingChatModel("fallback", streaming, off, usage, spending),
                wrapping.streamingFallback());
    }

    @Test
    void textForEmbeddingsAndSpeechIsNotTouched() {
        List<String> texts = List.of(CARD);

        assertSame(texts, off.hide(texts));
        assertEquals(CARD, off.hide(CARD));
    }

    private record FixedSource(ChatModel chat, StreamingChatModel streaming) implements TierSource {
        @Override
        public String kind() {
            return "openai";
        }

        @Override
        public ChatModel chat(String tier) {
            return chat;
        }

        @Override
        public StreamingChatModel streaming(String tier) {
            return streaming;
        }
    }
}
