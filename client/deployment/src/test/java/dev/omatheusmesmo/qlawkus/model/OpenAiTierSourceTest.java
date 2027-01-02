package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;

class OpenAiTierSourceTest {

    @Test
    void theOpenAiClientServesEveryTierByName() {
        ChatModel primary = new ChatModel() {
        };
        ChatModel secondary = new ChatModel() {
        };
        ChatModel fallback = new ChatModel() {
        };
        StreamingChatModel streamingPrimary = new StreamingChatModel() {
        };
        StreamingChatModel streamingSecondary = new StreamingChatModel() {
        };
        StreamingChatModel streamingFallback = new StreamingChatModel() {
        };
        OpenAiTierSource source = new OpenAiTierSource(primary, secondary, fallback, streamingPrimary,
                streamingSecondary, streamingFallback);

        assertEquals("openai", source.kind());
        assertSame(primary, source.chat("primary"));
        assertSame(secondary, source.chat("secondary"));
        assertSame(fallback, source.chat("fallback"));
        assertSame(streamingPrimary, source.streaming("primary"));
        assertSame(streamingSecondary, source.streaming("secondary"));
        assertSame(streamingFallback, source.streaming("fallback"));
        assertThrows(IllegalArgumentException.class, () -> source.chat("unknown"));
        assertThrows(IllegalArgumentException.class, () -> source.streaming("unknown"));
    }
}
