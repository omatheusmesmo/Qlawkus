package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;

/** What every {@link SessionStore} backend promises, run against markdown, PostgreSQL and both together. */
abstract class SessionStoreContract {

    static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    abstract SessionStore store();

    static Session task(String id, SessionStatus status, Instant at, SessionBinding... bindings) {
        return new Session(id, SessionKind.TASK, status, Lifetime.PERSISTENT, null, "title " + id, null, null, AT, at,
                at, null, null, List.of(bindings));
    }

    @Test
    void aFullSessionComesBackEqual() {
        Session session = new Session("task-1", SessionKind.TASK, SessionStatus.CLOSED, Lifetime.EPHEMERAL,
                Duration.ofMinutes(90), "Port billing", "Half way.", AT.plusSeconds(5), AT, AT.plusSeconds(10),
                AT.plusSeconds(20), AT.plusSeconds(30), "done",
                List.of(new SessionBinding("discord", "42", "7"), new SessionBinding("telegram", "9", null)));
        store().save(session);

        assertEquals(Optional.of(session), store().findRecorded("task-1"));
    }

    @Test
    void listFiltersByStatusAndPutsTheMostRecentlyActiveFirst() {
        Session old = task("a-old", SessionStatus.ACTIVE, AT);
        Session recent = task("b-recent", SessionStatus.ACTIVE, AT.plusSeconds(60));
        Session suspended = task("c-suspended", SessionStatus.SUSPENDED, AT.plusSeconds(30));
        Session closed = task("d-closed", SessionStatus.CLOSED, AT.plusSeconds(90));
        List.of(old, recent, suspended, closed).forEach(store()::save);

        assertEquals(List.of(closed, recent, suspended, old), store().list());
        assertEquals(List.of(recent, old), store().list(SessionStatus.ACTIVE));
        assertEquals(List.of(recent, suspended, old), store().list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED));
    }

    @Test
    void findByBindingIsExactAndNullMatchesOnlyNullAndClosedIsNeverFound() {
        Session wholeChat = task("whole", SessionStatus.ACTIVE, AT, new SessionBinding("discord", "42", null));
        Session thread = task("thread", SessionStatus.SUSPENDED, AT, new SessionBinding("discord", "42", "7"));
        Session closed = task("closed", SessionStatus.CLOSED, AT, new SessionBinding("slack", "C1", null));
        List.of(wholeChat, thread, closed).forEach(store()::save);

        assertEquals(Optional.of(wholeChat), store().findByBinding("discord", "42", null));
        assertEquals(Optional.of(thread), store().findByBinding("discord", "42", "7"));
        assertEquals(Optional.empty(), store().findByBinding("discord", "42", "8"));
        assertEquals(Optional.empty(), store().findByBinding("slack", "C1", null));
    }

    @Test
    void forgetRecordedDropsOnlyThatSession() {
        Session keep = task("keep-1", SessionStatus.ACTIVE, AT);
        Session drop = task("drop-1", SessionStatus.CLOSED, AT);
        store().save(keep);
        store().save(drop);

        store().forgetRecorded("drop-1");

        assertEquals(Optional.of(keep), store().findRecorded("keep-1"));
        assertEquals(Optional.empty(), store().findRecorded("drop-1"));
    }

    @Test
    void aNewerCopyReplacesAnOlderOneAndAnOlderCopyIsIgnored() {
        Session newer = task("task-1", SessionStatus.CLOSED, AT.plusSeconds(60),
                new SessionBinding("discord", "99", null));
        store().save(task("task-1", SessionStatus.ACTIVE, AT, new SessionBinding("discord", "42", null)));
        store().save(newer);
        store().save(task("task-1", SessionStatus.ACTIVE, AT, new SessionBinding("discord", "42", null)));

        assertEquals(Optional.of(newer), store().findRecorded("task-1"));
        assertEquals(List.of(newer), store().list());
    }

    @Test
    void savingTheSameInstantAgainReplacesTheBindings() {
        store().save(task("task-1", SessionStatus.ACTIVE, AT, new SessionBinding("discord", "42", null)));
        Session rebound = task("task-1", SessionStatus.ACTIVE, AT, new SessionBinding("telegram", "9", null));
        store().save(rebound);

        assertEquals(Optional.of(rebound), store().findRecorded("task-1"));
        assertEquals(Optional.empty(), store().findByBinding("discord", "42", null));
    }

    @Test
    void aConversationWithNoRecordIsSynthesizedButNeverListed() {
        Optional<Session> main = store().find(ConversationId.SHARED);

        assertTrue(main.isPresent());
        assertEquals(SessionKind.MAIN, main.get().kind());
        assertEquals(Optional.empty(), store().findRecorded(ConversationId.SHARED));
        assertEquals(Optional.empty(), store().find("unknown-conversation"));
        assertTrue(store().list().isEmpty());
    }

    @Test
    void anIdThatCannotBeStoredIsRefusedOnSaveAndFindsNothing() {
        assertThrows(IllegalArgumentException.class, () -> store().save(task("../escape", SessionStatus.ACTIVE, AT)));
        assertEquals(Optional.empty(), store().findRecorded("../escape"));
        assertEquals(Optional.empty(), store().findRecorded(""));
        assertEquals(Optional.empty(), store().findRecorded(null));
        assertTrue(store().list().isEmpty());
    }

    @Test
    void verifyWritableRecordsNothing() {
        store().verifyWritable();

        assertTrue(store().list().isEmpty());
    }
}
