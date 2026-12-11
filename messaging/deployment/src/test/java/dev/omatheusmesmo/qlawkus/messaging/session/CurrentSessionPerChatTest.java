package dev.omatheusmesmo.qlawkus.messaging.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.ProviderRegistry;
import dev.omatheusmesmo.qlawkus.session.DefaultSessionResolver;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionCompactionTracker;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CurrentSessionPerChatTest {

    private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");

    @ParameterizedTest
    @ValueSource(strings = {"telegram", "whatsapp"})
    void secondNewUnbindsThePreviousSessionForTheSameChat(String providerId) {
        RecordingStore store = new RecordingStore();
        SessionCommands commands = commandsFor(providerId, store);
        MessagingMessage place = MessagingMessage.text(providerId, "chat-1", "owner-1", "/new Alpha");
        commands.handle(place, m -> true);
        commands.handle(MessagingMessage.text(providerId, "chat-1", "owner-1", "/new Beta"), m -> true);

        List<Session> tasks = store.sessions.stream().filter(session -> session.kind() == SessionKind.TASK).toList();
        assertEquals(2, tasks.size());
        long boundToChat = tasks.stream().filter(session -> session.isBoundTo(providerId, "chat-1", null)).count();
        assertEquals(1, boundToChat);
        assertTrue(tasks.stream().anyMatch(session -> session.isBoundTo(providerId, "chat-1", null)
                && "Beta".equals(session.title())));
        assertFalse(tasks.stream().filter(session -> "Alpha".equals(session.title()))
                .anyMatch(session -> session.bindings().stream()
                        .anyMatch(binding -> providerId.equals(binding.providerId()))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"telegram", "whatsapp"})
    void confirmationNamesTheActiveSession(String providerId) {
        RecordingStore store = new RecordingStore();
        SessionCommands commands = commandsFor(providerId, store);
        String reply = commands.handle(MessagingMessage.text(providerId, "7", "u", "/new Payroll"), m -> true).text();
        assertEquals("Now in \"Payroll\". /sessions to switch.", reply);
    }

    @ParameterizedTest
    @ValueSource(strings = {"telegram", "whatsapp"})
    void taskRepliesGetAPrefixOnPlainChannels(String providerId) {
        SessionStore sessions = mock(SessionStore.class);
        ProviderRegistry providers = mock(ProviderRegistry.class);
        when(providers.capabilitiesOf(providerId)).thenReturn(ChannelCapabilities.NONE);
        when(sessions.find("task-1")).thenReturn(Optional.of(new Session("task-1", SessionKind.TASK, SessionStatus.ACTIVE,
                Lifetime.PERSISTENT, null, "Payroll", null, null, NOW, NOW, NOW, null, null, List.of())));
        SessionReplyPrefix prefix = new SessionReplyPrefix(providers, sessions);
        assertEquals("[task: Payroll] OK", prefix.apply(providerId, "task-1", "OK"));
        assertEquals("Hi", prefix.apply(providerId, ConversationId.SHARED, "Hi"));
    }

    private static SessionCommands commandsFor(String providerId, RecordingStore store) {
        AgentConfig config = mock(AgentConfig.class);
        AgentConfig.SharedContext shared = mock(AgentConfig.SharedContext.class);
        when(shared.enabled()).thenReturn(true);
        when(config.sharedContext()).thenReturn(shared);
        when(config.contextTtlMinutes()).thenReturn(60L);
        ProviderRegistry providers = mock(ProviderRegistry.class);
        when(providers.nativeThreadSessionsOf(providerId)).thenReturn(Optional.empty());
        WorkingMemoryStore transcripts = mock(WorkingMemoryStore.class);
        return new SessionCommands(store, new DefaultSessionResolver(store, config), providers, config, transcripts,
                new SessionCompactionTracker(), 32_000, new ConcurrentHashMap<>());
    }

    private static final class RecordingStore implements SessionStore {

        private final List<Session> sessions = new ArrayList<>();

        @Override
        public Optional<Session> findRecorded(String id) {
            return sessions.stream().filter(session -> session.id().equals(id)).findFirst();
        }

        @Override
        public List<Session> list(SessionStatus... statuses) {
            return List.copyOf(sessions);
        }

        @Override
        public void save(Session session) {
            sessions.removeIf(existing -> existing.id().equals(session.id()));
            sessions.add(session);
        }

        @Override
        public void forgetRecorded(String id) {
            sessions.removeIf(existing -> existing.id().equals(id));
        }

        @Override
        public void verifyWritable() {
        }
    }
}
