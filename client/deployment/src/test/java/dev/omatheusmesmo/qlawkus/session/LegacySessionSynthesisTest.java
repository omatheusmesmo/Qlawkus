package dev.omatheusmesmo.qlawkus.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSessionStore;

class LegacySessionSynthesisTest {

    @TempDir
    Path root;

    private static Session synthesized(String id) {
        return LegacySessions.synthesize(id).orElseThrow();
    }

    @Test
    void theSharedAndRestConversationsAreMainPersistentSessions() {
        for (String id : List.of(ConversationId.SHARED, ConversationId.REST)) {
            Session session = synthesized(id);
            assertEquals(id, session.id());
            assertEquals(SessionKind.MAIN, session.kind());
            assertEquals(Lifetime.PERSISTENT, session.lifetime());
            assertEquals(SessionStatus.ACTIVE, session.status());
        }
    }

    @Test
    void aCrewWorkerConversationIsAnEphemeralCrewSession() {
        Session session = synthesized(ConversationId.crew("0123456789abcdef", "writer"));

        assertEquals(SessionKind.CREW, session.kind());
        assertEquals(Lifetime.EPHEMERAL, session.lifetime());
        assertNull(session.ttl());
    }

    @Test
    void theSystemHeartbeatAndTriggerConversationsAreEphemeralSystemSessions() {
        for (String id : List.of(ConversationId.SYSTEM, ConversationId.HEARTBEAT, ConversationId.trigger("github-deploy"))) {
            Session session = synthesized(id);
            assertEquals(SessionKind.SYSTEM, session.kind());
            assertEquals(Lifetime.EPHEMERAL, session.lifetime());
        }
    }

    @Test
    void anUnknownIdAndAnArchivedTranscriptHaveNoSession() {
        assertEquals(Optional.empty(), LegacySessions.synthesize("some-random-id"));
        assertEquals(Optional.empty(), LegacySessions.synthesize(
                ConversationId.archived(ConversationId.SHARED, Instant.parse("2026-12-01T10:00:00Z"))));
        assertEquals(Optional.empty(), LegacySessions.synthesize(null));
        assertEquals(Optional.empty(), LegacySessions.synthesize(""));
    }

    @Test
    void findSynthesizesWhenNothingIsRecordedAndWritesNothing() throws Exception {
        Path dir = root.resolve("sessions");
        MarkdownSessionStore store = new MarkdownSessionStore(dir);

        Optional<Session> found = store.find(ConversationId.SHARED);

        assertTrue(found.isPresent());
        assertEquals(SessionKind.MAIN, found.get().kind());
        assertFalse(Files.exists(dir));
        try (Stream<Path> files = Files.walk(root)) {
            assertEquals(List.of(root), files.toList());
        }
        assertTrue(store.list().isEmpty());
    }

    @Test
    void aRecordedSessionWinsOverTheSynthesizedOne() {
        MarkdownSessionStore store = new MarkdownSessionStore(root.resolve("sessions"));
        Instant at = Instant.parse("2026-12-01T10:00:00Z");
        Session recorded = new Session(ConversationId.SHARED, SessionKind.MAIN, SessionStatus.SUSPENDED,
                Lifetime.PERSISTENT, null, "My main", null, null, at, at, at, null, null, List.of());
        store.save(recorded);

        assertEquals(Optional.of(recorded), store.find(ConversationId.SHARED));
    }
}
