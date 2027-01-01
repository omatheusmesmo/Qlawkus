package dev.omatheusmesmo.qlawkus.redaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.omatheusmesmo.qlawkus.usage.SpendGate;
import dev.omatheusmesmo.qlawkus.usage.UsageRecorder;

/** Off is the default, and nothing of the redaction may then stand between the agent and the provider. */
class RedactionOffTest {

    private static final String CARD = "4111111111111111";

    private final Redaction off = Redaction.disabled();
    private final UsageRecorder usage = mock(UsageRecorder.class);
    private final SpendGate spending = mock(SpendGate.class);
    private final ModelTiers tiers = new ModelTiers(off, usage, spending);

    @Test
    void theTiersAreTheCountedProviderModels() {
        ChatModel chat = new ChatModel() {
        };
        StreamingChatModel streaming = new StreamingChatModel() {
        };

        assertEquals(new TierChatModel("primary", chat, off, usage, spending), tiers.primary(chat));
        assertEquals(new TierChatModel("secondary", chat, off, usage, spending), tiers.secondary(chat));
        assertEquals(new TierChatModel("fallback", chat, off, usage, spending), tiers.fallback(chat));
        assertEquals(new TierStreamingChatModel("primary", streaming, off, usage, spending),
                tiers.streamingPrimary(streaming));
        assertEquals(new TierStreamingChatModel("secondary", streaming, off, usage, spending),
                tiers.streamingSecondary(streaming));
        assertEquals(new TierStreamingChatModel("fallback", streaming, off, usage, spending),
                tiers.streamingFallback(streaming));
    }

    @Test
    void textForEmbeddingsAndSpeechIsNotTouched() {
        List<String> texts = List.of(CARD);

        assertSame(texts, off.hide(texts));
        assertEquals(CARD, off.hide(CARD));
    }
}
