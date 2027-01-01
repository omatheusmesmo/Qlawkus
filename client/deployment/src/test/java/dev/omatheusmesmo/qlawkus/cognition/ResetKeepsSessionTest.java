package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle.ClearOutcome;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionLifecycle;
import dev.omatheusmesmo.qlawkus.session.SessionMailbox;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSessionStore;

class ResetKeepsSessionTest {

    @TempDir
    Path root;

    @Test
    void aResetOfAPersistentSessionClearsTheTranscriptAndTheSummaryButNotTheSession() {
        MarkdownSessionStore sessions = new MarkdownSessionStore(root);
        Instant now = Instant.now();
        sessions.save(new Session(ConversationId.SHARED, SessionKind.MAIN, SessionStatus.ACTIVE, Lifetime.PERSISTENT,
                null, "Schema migration", "Plan: schema first.", now, now, now, now, null, null, List.of()));
        WorkingMemoryStore store = mock(WorkingMemoryStore.class);
        AgentConfig config = mock(AgentConfig.class);
        when(config.contextTtlMinutes()).thenReturn(60L);
        TaskLedgers ledgers = mock(TaskLedgers.class);
        ConversationLifecycle lifecycle = new ConversationLifecycle(store,
                new SessionLifecycle(config, store, sessions, (previous, history) -> "unused", ledgers,
                        mock(PermissionService.class), new SessionMailbox(sessions)),
                ledgers, new SessionMailbox(sessions), mock(PermissionService.class));

        ClearOutcome outcome = lifecycle.clear(ConversationId.SHARED);

        assertEquals(ClearOutcome.CLEARED, outcome);
        verify(store).archiveMessages(ConversationId.SHARED);
        verify(ledgers).reset(ConversationId.SHARED);
        Session kept = sessions.findRecorded(ConversationId.SHARED).orElseThrow();
        assertNull(kept.summary());
        assertEquals(SessionStatus.ACTIVE, kept.status());
        assertEquals("Schema migration", kept.title());
    }
}
