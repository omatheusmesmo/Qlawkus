package dev.omatheusmesmo.qlawkus.messaging.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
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

class SessionCommandsTest {

    private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");

    private RecordingStore store;
    private SessionCommands commands;
    private WorkingMemoryStore transcripts;

    @BeforeEach
    void setUp() {
        store = new RecordingStore();
        transcripts = mock(WorkingMemoryStore.class);
        ProviderRegistry providers = mock(ProviderRegistry.class);
        when(providers.nativeThreadSessionsOf(anyString())).thenReturn(Optional.empty());
        commands = commandsWithProviders(providers);
    }

    private SessionCommands commandsWithProviders(ProviderRegistry providers) {
        AgentConfig config = mock(AgentConfig.class);
        AgentConfig.SharedContext shared = mock(AgentConfig.SharedContext.class);
        Mockito.when(shared.enabled()).thenReturn(true);
        Mockito.when(config.sharedContext()).thenReturn(shared);
        Mockito.when(config.contextTtlMinutes()).thenReturn(60L);
        return new SessionCommands(
                store,
                new DefaultSessionResolver(store, config),
                providers,
                config,
                transcripts,
                new SessionCompactionTracker(),
                32_000,
                new ConcurrentHashMap<>());
    }

    @Test
    void onlySessionCommandsAreRecognised() {
        assertTrue(SessionCommands.isCommand("/new"));
        assertTrue(SessionCommands.isCommand("/new@MyBot"));
        assertTrue(SessionCommands.isCommand("  /SESSIONS "));
        assertTrue(SessionCommands.isCommand("/resume 2"));
        assertTrue(SessionCommands.isCommand("/close confirm"));
        assertTrue(SessionCommands.isCommand("/context"));
        assertFalse(SessionCommands.isCommand("/newer"));
        assertFalse(SessionCommands.isCommand("try /new"));
        assertFalse(SessionCommands.isCommand(null));
    }

    @Test
    void aSenderOutsideTheAllowlistGetsNothing() {
        String reply = commands.handle(message("/sessions"), m -> false).text();

        assertEquals("Not authorized.", reply);
        assertEquals(0, store.saves);
    }

    @Test
    void newOnSlackNativeThreadTargetsThreadTsForTheConfirmation() {
        NativeThreadSessionSupport nativeThreads = mock(NativeThreadSessionSupport.class);
        ProviderRegistry providers = mock(ProviderRegistry.class);
        when(providers.nativeThreadSessionsOf("slack")).thenReturn(Optional.of(nativeThreads));
        when(providers.nativeThreadSessionsOf(anyString())).thenReturn(Optional.empty());
        when(providers.nativeThreadSessionsOf("slack")).thenReturn(Optional.of(nativeThreads));
        when(nativeThreads.placeForNew(any(), any())).thenReturn(Optional.of(
                new NativeThreadSessionSupport.NewSessionPlace(
                        new SessionBinding("slack", "C1", "1234.5678"), "C1")));
        SessionCommands slackCommands = commandsWithProviders(providers);
        SessionCommandResult result = slackCommands.handle(
                MessagingMessage.text("slack", "C1", "U1", "/new Payroll"), m -> true);
        assertEquals("C1", result.replyChatId());
        assertEquals(Optional.of("1234.5678"), result.replyThreadId());
    }

    @Test
    void newCreatesAPersistentTaskBoundHere() {
        String reply = commands.handle(message("/new Billing refactor"), m -> true).text();

        assertEquals("Now in \"Billing refactor\". /sessions to switch.", reply);
        assertEquals(1, store.sessions.size());
        Session saved = store.sessions.getFirst();
        assertEquals(SessionKind.TASK, saved.kind());
        assertEquals(Lifetime.PERSISTENT, saved.lifetime());
        assertTrue(saved.isBoundTo("telegram", "7", null));
    }

    @Test
    void newTempCreatesAnEphemeralTask() {
        commands.handle(message("/new temp Quick check"), m -> true).text();

        Session saved = store.sessions.getFirst();
        assertEquals(Lifetime.EPHEMERAL, saved.lifetime());
        assertEquals(java.time.Duration.ofMinutes(60), saved.ttl());
    }

    @Test
    void closeRefusesTheMainSession() {
        store.save(mainSession());

        String reply = commands.handle(message("/close"), m -> true).text();

        assertEquals("The main session cannot be closed.", reply);
    }

    @Test
    void closeNeedsConfirmation() {
        store.save(task("task-1", "work", new SessionBinding("telegram", "7", null)));

        String ask = commands.handle(message("/close"), m -> true).text();
        assertTrue(ask.contains("/close confirm"), ask);

        String done = commands.handle(message("/close confirm"), m -> true).text();
        assertTrue(done.contains("Closed"), done);
        verify(transcripts).archiveMessages("task-1");
        assertEquals(SessionStatus.CLOSED, store.findRecorded("task-1").orElseThrow().status());
    }

    @Test
    void closeConfirmKeywordWithoutPendingSelectsSessionTitle() {
        store.save(task("task-c", "confirm", new SessionBinding("telegram", "7", null)));
        store.save(task("task-1", "other", null));

        String ask = commands.handle(message("/close confirm"), m -> true).text();

        assertTrue(ask.contains("Send /close confirm confirm"), ask);
        assertTrue(ask.contains("task-c"), ask);
    }

    @Test
    void closeSessionTitleEndingWithConfirmIsNotParsedAsConfirmation() {
        store.save(task("task-pc", "project confirm", null));

        String ask = commands.handle(message("/close project confirm"), m -> true).text();

        assertTrue(ask.contains("project confirm"), ask);
        assertTrue(ask.contains("/close project confirm confirm"), ask);
    }

    @Test
    void closeConfirmAcceptsNumericIndexLikeResume() {
        store.save(task("task-1", "Alpha", null));
        store.save(task("task-2", "Beta", null));

        String ask = commands.handle(message("/close 2"), m -> true).text();
        assertTrue(ask.contains("Beta"), ask);

        String done = commands.handle(message("/close 2 confirm"), m -> true).text();
        assertTrue(done.contains("Closed"), done);
        assertEquals(SessionStatus.CLOSED, store.findRecorded("task-2").orElseThrow().status());
    }

    @Test
    void taskNumbersMatchEvenWhenTheMainSessionIsFirstInTheStore() {
        store.save(mainSession());
        store.save(task("task-1", "Invoices", null));
        store.save(task("task-2", "Reports", null));

        ProviderRegistry providers = mock(ProviderRegistry.class);
        when(providers.capabilitiesOf("telegram")).thenReturn(ChannelCapabilities.NONE);
        var cards = new SessionControlCards(store, providers).overview(message("/sessions"));
        assertTrue(cards.getFirst().lines().getFirst().value().startsWith("1. Invoices"));
        String listing = commands.handle(message("/sessions all"), m -> true).text();
        assertTrue(listing.contains("1. Invoices"), listing);
        assertTrue(commands.handle(message("/resume 1"), m -> true).text().contains("Invoices"));
        assertTrue(store.findRecorded("task-1").orElseThrow().isBoundTo("telegram", "7", null));
    }

    @Test
    void resumeByNumberAndByTitlePrefix() {
        store.save(task("task-1", "Alpha work", null));
        store.save(task("task-2", "Beta plan", null));

        String byNumber = commands.handle(message("/resume 2"), m -> true).text();
        assertEquals("Now in \"Beta plan\". /sessions to switch.", byNumber);
        assertTrue(store.findRecorded("task-2").orElseThrow().isBoundTo("telegram", "7", null));

        String byPrefix = commands.handle(message("/resume alp"), m -> true).text();
        assertEquals("Now in \"Alpha work\". /sessions to switch.", byPrefix);

        String byId = commands.handle(message("/resume task-1"), m -> true).text();
        assertEquals("Now in \"Alpha work\". /sessions to switch.", byId);
    }

    @Test
    void unknownResumeNumberListsSessions() {
        store.save(task("task-1", "Alpha", null));

        String reply = commands.handle(message("/resume 9"), m -> true).text();

        assertTrue(reply.contains("No session matches"), reply);
        assertTrue(reply.contains("Sessions:"), reply);
    }

    private static MessagingMessage message(String text) {
        return MessagingMessage.text("telegram", "7", "42", text);
    }

    private static Session task(String id, String title, SessionBinding binding) {
        List<SessionBinding> bindings = binding == null ? List.of() : List.of(binding);
        return new Session(id, SessionKind.TASK, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null, title, null, null,
                NOW, NOW, NOW, null, null, bindings);
    }

    private static Session mainSession() {
        return new Session(ConversationId.SHARED, SessionKind.MAIN, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null,
                "main", null, null, NOW, NOW, NOW, null, null,
                List.of(new SessionBinding("telegram", "7", null)));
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
            return sessions.stream()
                    .filter(session -> wanted.isEmpty() || wanted.contains(session.status()))
                    .sorted(Session.MOST_RECENT_FIRST)
                    .toList();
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
