package dev.omatheusmesmo.qlawkus.messaging.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
import dev.omatheusmesmo.qlawkus.messaging.ProviderRegistry;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;

class SessionPrefixTest {

    private SessionStore sessions;
    private SessionReplyPrefix prefix;

    @BeforeEach
    void setUp() {
        sessions = Mockito.mock(SessionStore.class);
        ProviderRegistry providers = Mockito.mock(ProviderRegistry.class);
        when(providers.capabilitiesOf("whatsapp")).thenReturn(ChannelCapabilities.NONE);
        when(providers.capabilitiesOf("discord")).thenReturn(
                ChannelCapabilities.of(2_000, ChannelCapabilities.Feature.NATIVE_THREADS, ChannelCapabilities.Feature.BUTTONS));
        prefix = new SessionReplyPrefix(providers, sessions);
    }

    @Test
    void aTaskOnAPlainChannelGetsAPrefix() {
        Instant now = Instant.parse("2026-12-10T12:00:00Z");
        when(sessions.find("task-1")).thenReturn(Optional.of(
                new Session("task-1", SessionKind.TASK, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null, "Billing",
                        null, null, now, now, now, null, null, List.of())));

        String out = prefix.apply("whatsapp", "task-1", "Done.");

        assertEquals("[task: Billing] Done.", out);
    }

    @Test
    void theMainSessionAndThreadedChannelsStayBare() {
        assertEquals("Hi", prefix.apply("whatsapp", ConversationId.SHARED, "Hi"));
        assertEquals("Hi", prefix.apply("discord", "task-1", "Hi"));
    }

    @Test
    void aSuspendedTaskIsNotPrefixed() {
        Instant now = Instant.parse("2026-12-10T12:00:00Z");
        when(sessions.find("task-2")).thenReturn(Optional.of(
                new Session("task-2", SessionKind.TASK, SessionStatus.SUSPENDED, Lifetime.PERSISTENT, null, "Paused",
                        null, null, now, now, now, null, null, List.of())));

        assertEquals("Done.", prefix.apply("whatsapp", "task-2", "Done."));
    }
}
