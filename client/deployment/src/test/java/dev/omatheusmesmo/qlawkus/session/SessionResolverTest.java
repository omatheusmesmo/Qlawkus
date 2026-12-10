package dev.omatheusmesmo.qlawkus.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The resolver is the only place that decides which conversation a message belongs to, so these tests pin the
 * ids every entry point used before it existed, and the order in which a binding, an origin and the main
 * session are tried.
 */
class SessionResolverTest {

    private static final Instant NOW = Instant.parse("2026-12-09T12:00:00Z");

    private RecordingStore store;
    private AgentConfig.SharedContext sharedContext;
    private DefaultSessionResolver resolver;

    @BeforeEach
    void setUp() {
        store = new RecordingStore();
        AgentConfig config = mock(AgentConfig.class);
        sharedContext = mock(AgentConfig.SharedContext.class);
        when(sharedContext.enabled()).thenReturn(true);
        when(config.sharedContext()).thenReturn(sharedContext);
        resolver = new DefaultSessionResolver(store, config);
    }

    private static Session task(String id, SessionStatus status, SessionBinding... bindings) {
        return new Session(id, SessionKind.TASK, status, Lifetime.PERSISTENT, null, "title", null, null, NOW, NOW,
                NOW, null, null, List.of(bindings));
    }

    private String idOf(SessionRequest request) {
        return resolver.resolve(request).id();
    }

    @Test
    void anExplicitSessionIdWinsOverAnyBinding() {
        store.save(task("task-1", SessionStatus.ACTIVE));
        store.save(task("task-2", SessionStatus.ACTIVE, new SessionBinding("discord", "c1", null)));

        String id = idOf(SessionRequest.chat("discord", "c1", null).inSession("task-1"));

        assertEquals("task-1", id);
    }

    @Test
    void anExplicitIdThatDoesNotExistIsRefused() {
        assertThrows(UnknownSessionException.class,
                () -> resolver.resolve(SessionRequest.of(SessionOrigin.REST).inSession("task-404")));
    }

    @Test
    void anExplicitIdOfAClosedSessionIsRefused() {
        store.save(task("task-1", SessionStatus.CLOSED));

        assertThrows(UnknownSessionException.class,
                () -> resolver.resolve(SessionRequest.of(SessionOrigin.REST).inSession("task-1")));
    }

    @Test
    void anExplicitIdOfASuspendedSessionIsAccepted() {
        store.save(task("task-1", SessionStatus.SUSPENDED));

        assertEquals("task-1", idOf(SessionRequest.of(SessionOrigin.CONSOLE).inSession("task-1")));
    }

    private static Session crew(String crewId, SessionBinding binding) {
        return new Session(ConversationId.CREW_PREFIX + crewId, SessionKind.CREW, SessionStatus.ACTIVE,
                Lifetime.EPHEMERAL, null, null, null, null, NOW, NOW, NOW, null, null, List.of(binding));
    }

    @Test
    void aCrewThreadBindingRecordsWhereTheCrewReportsAndNeverRoutesTheOwnersMessage() {
        store.save(crew("7f3a7f3a7f3a7f3a", new SessionBinding("discord", "c1", "t9")));

        assertEquals(ConversationId.SHARED, idOf(SessionRequest.chat("discord", "c1", "t9")));
    }

    @Test
    void aCrewThreadBindingLeavesTheChatOnItsOwnConversationWhenTheContextIsNotShared() {
        when(sharedContext.enabled()).thenReturn(false);
        store.save(crew("7f3a7f3a7f3a7f3a", new SessionBinding("discord", "c1", "t9")));

        assertEquals("discord:c1", idOf(SessionRequest.chat("discord", "c1", "t9")));
    }

    @Test
    void aTaskBoundToTheSameThreadStillWinsOverACrewBinding() {
        store.save(crew("7f3a7f3a7f3a7f3a", new SessionBinding("discord", "c1", "t9")));
        store.save(task("task-1", SessionStatus.ACTIVE, new SessionBinding("discord", "c1", "t9")));

        assertEquals("task-1", idOf(SessionRequest.chat("discord", "c1", "t9")));
    }

    @Test
    void aBoundThreadResolvesToItsSession() {
        store.save(task("task-1", SessionStatus.ACTIVE, new SessionBinding("discord", "c1", "t9")));

        assertEquals("task-1", idOf(SessionRequest.chat("discord", "c1", "t9")));
    }

    @Test
    void aBoundChatResolvesToItsSessionWhenTheMessageHasNoThread() {
        store.save(task("task-1", SessionStatus.ACTIVE, new SessionBinding("discord", "c1", null)));

        assertEquals("task-1", idOf(SessionRequest.chat("discord", "c1", null)));
    }

    @Test
    void aThreadWithoutABindingNeverBorrowsTheSessionOfItsChat() {
        store.save(task("task-1", SessionStatus.ACTIVE, new SessionBinding("discord", "c1", null)));

        assertEquals(ConversationId.SHARED, idOf(SessionRequest.chat("discord", "c1", "t-unbound")));
    }

    @Test
    void aClosedSessionBindingIsIgnored() {
        store.save(task("task-1", SessionStatus.CLOSED, new SessionBinding("discord", "c1", null)));

        assertEquals(ConversationId.SHARED, idOf(SessionRequest.chat("discord", "c1", null)));
    }

    @Test
    void theHeartbeatAndTheStartupThoughtKeepTheirOwnConversations() {
        assertEquals(ConversationId.HEARTBEAT, idOf(SessionRequest.of(SessionOrigin.HEARTBEAT)));
        assertEquals(ConversationId.SYSTEM, idOf(SessionRequest.of(SessionOrigin.STARTUP)));
    }

    @Test
    void theHeartbeatSessionIsASystemSessionThatNeverExpiresByItself() {
        Session heartbeat = resolver.resolve(SessionRequest.of(SessionOrigin.HEARTBEAT));

        assertEquals(SessionKind.SYSTEM, heartbeat.kind());
        assertEquals(Lifetime.EPHEMERAL, heartbeat.lifetime());
    }

    @Test
    void everyOwnerFacingOriginResolvesToTheMainSessionWhenContextIsShared() {
        for (SessionOrigin origin : List.of(SessionOrigin.REST, SessionOrigin.CONSOLE, SessionOrigin.VOICE,
                SessionOrigin.SCHEDULE)) {
            Session session = resolver.resolve(SessionRequest.of(origin));
            assertEquals(ConversationId.SHARED, session.id(), origin.name());
            assertEquals(SessionKind.MAIN, session.kind(), origin.name());
        }
        assertEquals(ConversationId.SHARED, idOf(SessionRequest.of(SessionOrigin.ROUTINE, "discord", "c1")));
        assertEquals(ConversationId.SHARED, idOf(SessionRequest.chat("telegram", "c2", null)));
    }

    @Test
    void withoutSharedContextAChatKeepsItsOwnConversationPerProviderAndChat() {
        when(sharedContext.enabled()).thenReturn(false);

        Session session = resolver.resolve(SessionRequest.chat("discord", "c1", null));

        assertEquals("discord:c1", session.id());
        assertEquals(SessionKind.MAIN, session.kind());
        assertEquals(Lifetime.PERSISTENT, session.lifetime());
    }

    @Test
    void withoutSharedContextAThreadStaysInTheConversationOfItsChat() {
        when(sharedContext.enabled()).thenReturn(false);

        assertEquals("discord:c1", idOf(SessionRequest.chat("discord", "c1", "t-unbound")));
    }

    @Test
    void withoutSharedContextTheRestOriginsUseTheRestConversation() {
        when(sharedContext.enabled()).thenReturn(false);

        for (SessionOrigin origin : List.of(SessionOrigin.REST, SessionOrigin.CONSOLE, SessionOrigin.VOICE,
                SessionOrigin.SCHEDULE)) {
            assertEquals(ConversationId.REST, idOf(SessionRequest.of(origin)), origin.name());
        }
    }

    @Test
    void withoutSharedContextARoutineAnswersInTheChatItDeliversTo() {
        when(sharedContext.enabled()).thenReturn(false);

        assertEquals("discord:c1", idOf(SessionRequest.of(SessionOrigin.ROUTINE, "discord", "c1")));
    }

    @Test
    void theHeartbeatIsNotAffectedBySharedContext() {
        when(sharedContext.enabled()).thenReturn(false);

        assertEquals(ConversationId.HEARTBEAT, idOf(SessionRequest.of(SessionOrigin.HEARTBEAT)));
    }

    @Test
    void resolvingNeverRecordsAnything() {
        resolver.resolve(SessionRequest.chat("discord", "c1", "t1"));
        resolver.resolve(SessionRequest.of(SessionOrigin.HEARTBEAT));
        resolver.resolve(SessionRequest.of(SessionOrigin.REST));

        assertEquals(0, store.saves);
    }

    private static final class RecordingStore implements SessionStore {

        private final List<Session> sessions = new ArrayList<>();
        int saves;

        @Override
        public Optional<Session> findRecorded(String id) {
            return sessions.stream().filter(session -> session.id().equals(id)).findFirst();
        }

        @Override
        public List<Session> list(SessionStatus... statuses) {
            List<SessionStatus> wanted = List.of(statuses);
            return sessions.stream().filter(session -> wanted.isEmpty() || wanted.contains(session.status()))
                    .sorted(Session.MOST_RECENT_FIRST).toList();
        }

        @Override
        public void save(Session session) {
            saves++;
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
