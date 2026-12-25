package dev.omatheusmesmo.qlawkus.messaging.session;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities.Feature;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.ProviderRegistry;

class SessionThreadHintsTest {

    private final ProviderRegistry providers = Mockito.mock(ProviderRegistry.class);

    @Test
    void anUnboundDiscordThreadInTheMainConversationGetsANewHint() {
        when(providers.capabilitiesOf("discord")).thenReturn(
                ChannelCapabilities.of(2_000, Feature.NATIVE_THREADS));

        String out = SessionThreadHints.appendIfNeeded(
                MessagingMessage.text("discord", "42", "u", "hello").inThread("777", ""),
                ConversationId.SHARED,
                "Hi",
                providers);

        assertTrue(out.contains("/new"), out);
    }

    @Test
    void aBoundTaskConversationDoesNotGetTheHint() {
        when(providers.capabilitiesOf("discord")).thenReturn(
                ChannelCapabilities.of(2_000, Feature.NATIVE_THREADS));

        String out = SessionThreadHints.appendIfNeeded(
                MessagingMessage.text("discord", "42", "u", "hello").inThread("777", ""),
                "task-9",
                "Hi",
                providers);

        assertFalse(out.contains("/new"));
    }

    @Test
    void anUnboundTelegramTopicGetsTheHintWhenTopicsAreDeclared() {
        when(providers.capabilitiesOf("telegram")).thenReturn(
                ChannelCapabilities.of(4_096, Feature.TOPICS));

        String out = SessionThreadHints.appendIfNeeded(
                MessagingMessage.text("telegram", "42", "u", "hello").inTelegramTopic("99", ""),
                ConversationId.SHARED,
                "Hi",
                providers);

        assertTrue(out.contains("/new"), out);
    }
}
