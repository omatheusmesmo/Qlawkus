package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;

class DiscordCrewSessionsTest {

    private final InMemorySessionStore store = new InMemorySessionStore();

    private DiscordCrewSessions restarted() {
        DiscordCrewSessions sessions = new DiscordCrewSessions(store);
        sessions.warm();
        return sessions;
    }

    @Test
    void parentChannelForThreadReversesTheThreadMapping() {
        DiscordCrewSessions sessions = new DiscordCrewSessions(store);
        sessions.remember("7f3a", new DiscordCrewSessions.CrewPlace("42", "99", Optional.of("777")));

        assertEquals(Optional.of("42"), sessions.parentChannelForThread("777"));
        assertEquals(Optional.empty(), sessions.parentChannelForThread("other"));
    }

    @Test
    void theThreadOfACrewIsStillFoundAfterARestart() {
        new DiscordCrewSessions(store).remember("7f3a", new DiscordCrewSessions.CrewPlace("42", "99",
                Optional.of("777")));

        DiscordCrewSessions afterRestart = restarted();

        assertEquals(Optional.of("7f3a"), afterRestart.crewForThread("777"));
        assertEquals(Optional.of("42"), afterRestart.parentChannelForThread("777"));
        assertEquals(Optional.of("777"), afterRestart.threadId("7f3a"));
    }

    @Test
    void theCardMessageStaysInMemoryAndIsGoneAfterARestart() {
        new DiscordCrewSessions(store).remember("7f3a", new DiscordCrewSessions.CrewPlace("42", "99",
                Optional.of("777")));

        assertEquals(Optional.empty(), restarted().cardMessageId("7f3a"));
    }

    @Test
    void theCrewIsRecordedAsAnEphemeralCrewSessionBoundToItsThread() {
        new DiscordCrewSessions(store).remember("7f3a", new DiscordCrewSessions.CrewPlace("42", "99",
                Optional.of("777")));

        Session recorded = store.recorded.get("qlawkus-crew-7f3a");
        assertEquals(SessionKind.CREW, recorded.kind());
        assertEquals(SessionStatus.ACTIVE, recorded.status());
        assertEquals(Lifetime.EPHEMERAL, recorded.lifetime());
        assertEquals(List.of(new SessionBinding("discord", "42", "777")), recorded.bindings());
    }

    @Test
    void aCardWithoutAThreadYetIsNotRecorded() {
        new DiscordCrewSessions(store).remember("7f3a", new DiscordCrewSessions.CrewPlace("42", "99",
                Optional.empty()));

        assertTrue(store.recorded.isEmpty());
    }

    @Test
    void aSecondCardForTheSameCrewKeepsTheThreadItAlreadyHas() {
        DiscordCrewSessions sessions = new DiscordCrewSessions(store);
        sessions.remember("7f3a", new DiscordCrewSessions.CrewPlace("42", "99", Optional.of("777")));

        sessions.remember("7f3a", new DiscordCrewSessions.CrewPlace("42", "100", Optional.empty()));

        assertEquals(Optional.of("777"), sessions.threadId("7f3a"));
        assertEquals(Optional.of("100"), sessions.cardMessageId("7f3a"));
        assertEquals(Optional.of("7f3a"), restarted().crewForThread("777"));
    }

    @Test
    void everyCrewKeepsItsThreadWhateverTheNumberOfNewerOnes() {
        DiscordCrewSessions sessions = new DiscordCrewSessions(store);
        sessions.remember("first", new DiscordCrewSessions.CrewPlace("42", "1", Optional.of("thread-first")));
        for (int crew = 0; crew < 200; crew++) {
            sessions.remember("crew-" + crew, new DiscordCrewSessions.CrewPlace("42", "m" + crew,
                    Optional.of("thread-" + crew)));
        }

        DiscordCrewSessions afterRestart = restarted();

        assertEquals(Optional.of("first"), sessions.crewForThread("thread-first"));
        assertEquals(Optional.of("first"), afterRestart.crewForThread("thread-first"));
        assertEquals(Optional.of("crew-199"), afterRestart.crewForThread("thread-199"));
    }

    @Test
    void aStoreThatCannotWriteDoesNotStopTheCrewFromBeingRemembered() {
        store.failOnSave = new IllegalStateException("read-only file system");
        DiscordCrewSessions sessions = new DiscordCrewSessions(store);

        assertDoesNotThrow(() -> sessions.remember("7f3a",
                new DiscordCrewSessions.CrewPlace("42", "99", Optional.of("777"))));

        assertEquals(Optional.of("7f3a"), sessions.crewForThread("777"));
    }

    @Test
    void aLookupNeverReadsTheStore() {
        DiscordCrewSessions sessions = restarted();
        int listed = store.listCalls;

        sessions.crewForThread("unknown-thread");
        sessions.parentChannelForThread("unknown-thread");

        assertEquals(listed, store.listCalls);
    }

    @Test
    void onlyDiscordCrewSessionsWithAThreadAreLoadedAtStartup() {
        Instant now = Instant.parse("2026-12-09T12:00:00Z");
        store.save(new Session("task-1", SessionKind.TASK, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null, "t",
                null, null, now, now, now, null, null, List.of(new SessionBinding("discord", "42", "555"))));
        store.save(new Session("qlawkus-crew-other", SessionKind.CREW, SessionStatus.ACTIVE, Lifetime.EPHEMERAL,
                null, null, null, null, now, now, now, null, null,
                List.of(new SessionBinding("telegram", "42", "556"))));

        DiscordCrewSessions sessions = restarted();

        assertEquals(Optional.empty(), sessions.crewForThread("555"));
        assertEquals(Optional.empty(), sessions.crewForThread("556"));
    }
}
