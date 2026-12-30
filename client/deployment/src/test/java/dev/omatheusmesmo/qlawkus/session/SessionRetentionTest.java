package dev.omatheusmesmo.qlawkus.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.store.SessionStore;

class SessionRetentionTest {

    private AgentConfig config;
    private AgentConfig.SessionSettings settings;

    @BeforeEach
    void setUp() {
        config = mock(AgentConfig.class);
        settings = mock(AgentConfig.SessionSettings.class);
        when(config.session()).thenReturn(settings);
        when(settings.closedRetentionDays()).thenReturn(30);
    }

    @Test
    void purgeContinuesAfterForgetRecordedIOException() {
        Instant old = Instant.now().minus(40, ChronoUnit.DAYS);
        FeedbackStore feedback = mock(FeedbackStore.class);
        RecordingStore store = new RecordingStore(
                List.of(closed("keep-fail", old), closed("purge-ok", old)));

        new SessionRetention(config, store, feedback).purgeClosedSessions();

        assertEquals(List.of("keep-fail", "purge-ok"), store.forgotten);
        verify(feedback).deleteByConversation("purge-ok");
    }

    private static Session closed(String id, Instant closedAt) {
        return new Session(id, SessionKind.TASK, SessionStatus.CLOSED, Lifetime.PERSISTENT, null, id, null, null,
                closedAt, closedAt, closedAt, closedAt, null, List.of());
    }

    private static final class RecordingStore implements SessionStore {
        private final List<Session> sessions;
        private final List<String> forgotten = new ArrayList<>();

        RecordingStore(List<Session> sessions) {
            this.sessions = sessions;
        }

        @Override
        public Optional<Session> findRecorded(String id) {
            return sessions.stream().filter(s -> s.id().equals(id)).findFirst();
        }

        @Override
        public List<Session> list(SessionStatus... statuses) {
            return sessions;
        }

        @Override
        public void save(Session session) {
        }

        @Override
        public void forgetRecorded(String id) {
            forgotten.add(id);
            if ("keep-fail".equals(id)) {
                throw new UncheckedIOException(new java.io.IOException("locked"));
            }
        }

        @Override
        public void verifyWritable() {
        }
    }
}
