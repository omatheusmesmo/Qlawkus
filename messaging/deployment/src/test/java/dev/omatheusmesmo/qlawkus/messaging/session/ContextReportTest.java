package dev.omatheusmesmo.qlawkus.messaging.session;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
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

class ContextReportTest {

    private SessionCommands commands;
    private SessionCompactionTracker compaction;

    @BeforeEach
    void setUp() {
        SessionStore store = mock(SessionStore.class);
        AgentConfig config = mock(AgentConfig.class);
        AgentConfig.SharedContext shared = mock(AgentConfig.SharedContext.class);
        when(shared.enabled()).thenReturn(true);
        when(config.sharedContext()).thenReturn(shared);
        when(config.contextTtlMinutes()).thenReturn(60L);
        Instant now = Instant.parse("2026-12-10T12:00:00Z");
        Session task = new Session("task-9", SessionKind.TASK, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null,
                "Refactor", "A summary", now, now, now, now, null, null,
                List.of(new SessionBinding("telegram", "7", null)));
        when(store.findByBinding("telegram", "7", null)).thenReturn(Optional.of(task));
        when(store.find("task-9")).thenReturn(Optional.of(task));
        when(store.list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED)).thenReturn(List.of(task));
        compaction = new SessionCompactionTracker();
        compaction.recordSnapshot("task-9",
                new SessionCompactionTracker.SessionSnapshot(2, now.minusSeconds(300), 8_000, 32_000));
        ProviderRegistry providers = mock(ProviderRegistry.class);
        when(providers.nativeThreadSessionsOf(anyString())).thenReturn(Optional.empty());
        commands = new SessionCommands(
                store,
                new DefaultSessionResolver(store, config),
                providers,
                config,
                mock(WorkingMemoryStore.class),
                compaction,
                32_000,
                new ConcurrentHashMap<>());
    }

    @Test
    void contextShowsTokensPercentAndCompactionsWithoutMessageText() {
        String reply = commands.handle(MessagingMessage.text("telegram", "7", "1", "/context"), m -> true).text();

        assertTrue(reply.contains("8000 / 32000"), reply);
        assertTrue(reply.contains("(25%)"), reply);
        assertTrue(reply.contains("Compactions: 2"), reply);
        assertTrue(reply.contains("Summary: yes"), reply);
        assertFalse(reply.contains("A summary"));
    }
}
