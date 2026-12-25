package dev.omatheusmesmo.qlawkus.store.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;

class SessionJsonTest {

    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    @Test
    void aFullSessionSurvivesAWriteAndARead() {
        Session session = new Session("task-1", SessionKind.TASK, SessionStatus.SUSPENDED, Lifetime.EPHEMERAL,
                Duration.ofMinutes(90), "Port the billing module", "Half way through the invoices.",
                AT.plusSeconds(5), AT, AT.plusSeconds(10), AT.plusSeconds(20), AT.plusSeconds(30), "done",
                List.of(new SessionBinding("discord", "42", "7"), new SessionBinding("telegram", "9", null)));

        assertEquals(session, SessionJson.read(SessionJson.write(session)));
    }

    @Test
    void fieldsNobodyKnowsAreIgnoredAndMissingOptionalOnesAreDefaulted() {
        Session read = SessionJson.read("""
                {"id":"task-2","kind":"TASK","createdAt":"2026-12-01T10:00:00Z","futureField":{"a":1}}
                """);

        assertEquals("task-2", read.id());
        assertEquals(SessionStatus.ACTIVE, read.status());
        assertEquals(Lifetime.PERSISTENT, read.lifetime());
        assertEquals(AT, read.lastActivityAt());
        assertEquals(AT, read.updatedAt());
        assertNull(read.ttl());
        assertNull(read.title());
        assertNull(read.closedAt());
        assertEquals(List.of(), read.bindings());
    }

    @Test
    void aTtlWrittenAsWholeSecondsIsAccepted() {
        Session read = SessionJson.read("""
                {"id":"t","kind":"TASK","createdAt":"2026-12-01T10:00:00Z","lifetime":"EPHEMERAL","ttl":1800}
                """);

        assertEquals(Duration.ofMinutes(30), read.ttl());
    }

    @Test
    void aRecordWithoutAnIdOrAKindOrAnUnknownKindIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> SessionJson.read("{\"kind\":\"TASK\",\"createdAt\":\"2026-12-01T10:00:00Z\"}"));
        assertThrows(IllegalArgumentException.class,
                () -> SessionJson.read("{\"id\":\"x\",\"createdAt\":\"2026-12-01T10:00:00Z\"}"));
        assertThrows(IllegalArgumentException.class,
                () -> SessionJson.read("{\"id\":\"x\",\"kind\":\"BOGUS\",\"createdAt\":\"2026-12-01T10:00:00Z\"}"));
        assertThrows(IllegalArgumentException.class, () -> SessionJson.read("[]"));
    }
}
