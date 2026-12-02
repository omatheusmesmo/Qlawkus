package dev.omatheusmesmo.qlawkus.cognition;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ConversationLifecycleTest {

    private final WorkingMemoryStore store = mock(WorkingMemoryStore.class);
    private final AgentConfig config = mock(AgentConfig.class);
    private ConversationLifecycle lifecycle;

    @BeforeEach
    void sixtyMinuteTtl() {
        when(config.contextTtlMinutes()).thenReturn(60L);
        lifecycle = new ConversationLifecycle(config, store);
    }

    private void lastActivityAgo(String memoryId, Duration ago) {
        when(store.lastActivity(memoryId)).thenReturn(Instant.now().minus(ago));
    }

    @Test
    void aConversationIdleForTheTtlIsArchivedBeforeTheNextTurn() {
        lastActivityAgo(ConversationId.SHARED, Duration.ofMinutes(61));

        lifecycle.beforeTurn(ConversationId.SHARED);

        verify(store).archiveMessages(ConversationId.SHARED);
    }

    @Test
    void aRecentConversationIsKept() {
        lastActivityAgo(ConversationId.SHARED, Duration.ofMinutes(59));

        lifecycle.beforeTurn(ConversationId.SHARED);

        verify(store, never()).archiveMessages(anyString());
    }

    @Test
    void anEmptyConversationHasNothingToArchive() {
        lifecycle.beforeTurn(ConversationId.SHARED);

        verify(store, never()).archiveMessages(anyString());
    }

    @Test
    void aZeroTtlNeverResets() {
        when(config.contextTtlMinutes()).thenReturn(0L);
        lastActivityAgo(ConversationId.SHARED, Duration.ofDays(3));

        lifecycle.beforeTurn(ConversationId.SHARED);

        verify(store, never()).archiveMessages(anyString());
    }

    @Test
    void unattendedConversationsManageTheirOwnMemory() {
        String crew = ConversationId.crew("0123456789abcdef", "researcher");
        lastActivityAgo(crew, Duration.ofDays(3));
        lastActivityAgo(ConversationId.HEARTBEAT, Duration.ofDays(3));

        lifecycle.beforeTurn(crew);
        lifecycle.beforeTurn(ConversationId.HEARTBEAT);

        verify(store, never()).archiveMessages(anyString());
    }

    @Test
    void aRequestedClearHappensWhenThatConversationsTurnEndsAndOnlyOnce() {
        lifecycle.requestClear(ConversationId.SHARED);

        lifecycle.afterTurn("telegram:42");
        verify(store, never()).archiveMessages(anyString());

        lifecycle.afterTurn(ConversationId.SHARED);
        lifecycle.afterTurn(ConversationId.SHARED);
        verify(store).archiveMessages(ConversationId.SHARED);
    }

    @Test
    void aTurnEndWithNoRequestKeepsTheConversation() {
        lifecycle.afterTurn(ConversationId.SHARED);

        verify(store, never()).archiveMessages(anyString());
    }
}
