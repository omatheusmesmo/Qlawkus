package dev.omatheusmesmo.qlawkus.redaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.omatheusmesmo.qlawkus.model.TierSource;
import dev.omatheusmesmo.qlawkus.usage.SpendGate;
import dev.omatheusmesmo.qlawkus.usage.UsageRecorder;

class TierSourcePickTest {

    @Test
    void theSourceOfTheActivePrefixIsChosen() {
        ChatModel chat = new ChatModel() {
        };
        StreamingChatModel streaming = new StreamingChatModel() {
        };
        TierSource openai = source("openai", chat, streaming);
        TierSource other = source("other", new ChatModel() {
        }, new StreamingChatModel() {
        });

        TierSource picked = ModelTiers.pick(List.of(other, openai), "openai");

        assertSame(openai, picked);
        assertSame(chat, picked.chat("primary"));
        assertSame(streaming, picked.streaming("secondary"));
    }

    @Test
    void aMissingSourceFailsTheStart() {
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> ModelTiers.pick(List.of(), "openai"));

        assertEquals("No chat client for openai.", failure.getMessage());
    }

    @Test
    void aMissingAnthropicSourceNamesTheMissingCapability() {
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> ModelTiers.pick(List.of(), "anthropic"));

        assertEquals("No chat client for anthropic. Add the model.anthropic capability to use LLM_KIND=anthropic.",
                failure.getMessage());
    }

    @Test
    void duplicateSourcesFailTheStart() {
        ChatModel chat = new ChatModel() {
        };
        StreamingChatModel streaming = new StreamingChatModel() {
        };

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> ModelTiers.pick(List.of(source("openai", chat, streaming), source("OPENAI", chat, streaming)),
                        "openai"));

        assertEquals("More than one chat client for openai.", failure.getMessage());
    }

    @Test
    void theTiersWrapWhatTheSourceGives() {
        ChatModel chat = new ChatModel() {
        };
        Redaction off = Redaction.disabled();
        UsageRecorder usage = mock(UsageRecorder.class);
        SpendGate spending = mock(SpendGate.class);
        ModelTiers tiers = new ModelTiers(off, usage, spending, source("openai", chat, new StreamingChatModel() {
        }));

        assertEquals(new TierChatModel("primary", chat, off, usage, spending), tiers.primary());
        assertEquals(new TierChatModel("fallback", chat, off, usage, spending), tiers.fallback());
    }

    private static TierSource source(String kind, ChatModel chat, StreamingChatModel streaming) {
        return new TierSource() {
            @Override
            public String kind() {
                return kind;
            }

            @Override
            public ChatModel chat(String tier) {
                return chat;
            }

            @Override
            public StreamingChatModel streaming(String tier) {
                return streaming;
            }
        };
    }
}
