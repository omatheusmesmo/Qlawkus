package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle.ClearOutcome;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.SessionLifecycle;
import dev.omatheusmesmo.qlawkus.session.SessionMailbox;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;

class ConversationLifecycleTest {

    private final WorkingMemoryStore store = mock(WorkingMemoryStore.class);
    private final AgentConfig config = mock(AgentConfig.class);
    private final AgentConfig.SessionSettings settings = mock(AgentConfig.SessionSettings.class);
    private final TaskLedgers ledgers = mock(TaskLedgers.class);
    private ConversationLifecycle lifecycle;

    @BeforeEach
    void sixtyMinuteTtl() {
        when(config.contextTtlMinutes()).thenReturn(60L);
        when(config.session()).thenReturn(settings);
        when(settings.mainLifetime()).thenReturn(Lifetime.EPHEMERAL);
        lifecycle = new ConversationLifecycle(store,
                new SessionLifecycle(config, store, mock(SessionStore.class), (previous, history) -> "unused",
                        ledgers, mock(PermissionService.class), new SessionMailbox(mock(SessionStore.class))),
                ledgers, new SessionMailbox(mock(SessionStore.class)), mock(PermissionService.class));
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

    @Test
    void aResetWithNoTurnRunningArchivesAtOnce() {
        assertEquals(ClearOutcome.CLEARED, lifecycle.clear(ConversationId.SHARED));

        verify(store).archiveMessages(ConversationId.SHARED);
    }

    @Test
    void aResetDuringATurnWaitsForThatTurnToEnd() {
        AgentTurn turn = AgentTurn.open(ConversationId.SHARED, "discord", false);
        try {
            assertEquals(ClearOutcome.AFTER_TURN, lifecycle.clear(ConversationId.SHARED));
            verify(store, never()).archiveMessages(anyString());
        } finally {
            turn.close("ok");
        }

        lifecycle.afterTurn(ConversationId.SHARED);
        lifecycle.afterTurn(ConversationId.SHARED);
        verify(store).archiveMessages(ConversationId.SHARED);
    }

    @Test
    void aResetLeavesUnattendedConversationsAlone() {
        String crew = ConversationId.crew("0123456789abcdef", "researcher");

        assertEquals(ClearOutcome.UNATTENDED, lifecycle.clear(crew));
        assertEquals(ClearOutcome.UNATTENDED, lifecycle.clear(ConversationId.HEARTBEAT));

        verify(store, never()).archiveMessages(anyString());
    }

    @Test
    void theResetCommandIsRecognisedWithABotSuffixAndInAnyCase() {
        assertTrue(ConversationLifecycle.isResetCommand("/reset"));
        assertTrue(ConversationLifecycle.isResetCommand("  /RESET "));
        assertTrue(ConversationLifecycle.isResetCommand("/reset@qlawkus_bot"));

        assertFalse(ConversationLifecycle.isResetCommand("/resets"));
        assertFalse(ConversationLifecycle.isResetCommand("/reset everything"));
        assertFalse(ConversationLifecycle.isResetCommand("reset"));
        assertFalse(ConversationLifecycle.isResetCommand(null));
    }
}
