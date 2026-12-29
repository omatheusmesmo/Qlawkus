package dev.omatheusmesmo.qlawkus.redaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;

/** Off is the default, and nothing of the redaction may then stand between the agent and the provider. */
class RedactionOffTest {

    private static final String CARD = "4111111111111111";

    private final Redaction off = Redaction.disabled();
    private final ModelTiers tiers = new ModelTiers(off);

    @Test
    void theTiersAreTheBareProviderModels() {
        ChatModel chat = new ChatModel() {
        };
        StreamingChatModel streaming = new StreamingChatModel() {
        };

        assertSame(chat, tiers.primary(chat));
        assertSame(chat, tiers.secondary(chat));
        assertSame(chat, tiers.fallback(chat));
        assertSame(streaming, tiers.streamingPrimary(streaming));
        assertSame(streaming, tiers.streamingSecondary(streaming));
        assertSame(streaming, tiers.streamingFallback(streaming));
    }

    @Test
    void textForEmbeddingsAndSpeechIsNotTouched() {
        List<String> texts = List.of(CARD);

        assertSame(texts, off.hide(texts));
        assertEquals(CARD, off.hide(CARD));
    }
}
