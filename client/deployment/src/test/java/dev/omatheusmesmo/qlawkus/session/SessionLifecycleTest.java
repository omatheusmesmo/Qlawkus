package dev.omatheusmesmo.qlawkus.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.session.SessionLifecycle.Change;
import dev.omatheusmesmo.qlawkus.session.SessionLifecycle.TurnStart;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSessionStore;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SessionLifecycleTest {

    private static final String MAIN = ConversationId.SHARED;

    @TempDir
    Path root;

    private final WorkingMemoryStore transcript = mock(WorkingMemoryStore.class);
    private final AgentConfig config = mock(AgentConfig.class);
    private final AgentConfig.SessionSettings settings = mock(AgentConfig.SessionSettings.class);
    private final List<List<ChatMessage>> summarized = new ArrayList<>();
    private final List<String> previousSummaries = new ArrayList<>();
    private MarkdownSessionStore sessions;
    private SessionSummarizer summarizer;
    private SessionLifecycle lifecycle;
    private List<ChatMessage> messages;

    @BeforeEach
    void aSixtyMinuteLimitAndAPersistentMainSession() {
        when(config.contextTtlMinutes()).thenReturn(60L);
        when(config.session()).thenReturn(settings);
        when(settings.mainLifetime()).thenReturn(Lifetime.PERSISTENT);
        sessions = new MarkdownSessionStore(root.resolve("sessions"));
        messages = List.of(UserMessage.from("plan the migration"), AiMessage.from("step one is the schema"),
                UserMessage.from("go on"));
        when(transcript.getMessages(anyString())).thenAnswer(invocation -> messages);
        summarizer = (previous, history) -> {
            previousSummaries.add(previous);
            summarized.add(history);
            return "Plan: migrate the schema first.";
        };
        lifecycle = new SessionLifecycle(config, transcript, sessions, (previous, history) ->
                summarizer.summarize(previous, history), mock(TaskLedgers.class));
    }

    private Session recorded(String id, SessionStatus status, Duration idle) {
        Instant at = Instant.now().minus(idle);
        Session session = new Session(id, SessionKind.MAIN, status, Lifetime.PERSISTENT, null, null,
                status == SessionStatus.SUSPENDED ? "Earlier summary." : null, null, at.minus(Duration.ofDays(1)), at,
                at, null, null, List.of());
        sessions.save(session);
        return session;
    }

    private Session stored(String id) {
        return sessions.findRecorded(id).orElseThrow();
    }

    private void lastMessageAgo(String id, Duration ago) {
        when(transcript.lastActivity(id)).thenReturn(Instant.now().minus(ago));
    }

    private void nothingWasRemoved() {
        verify(transcript, never()).archiveMessages(anyString());
        verify(transcript, never()).deleteMessages(anyString());
        verify(transcript, never()).updateMessages(anyString(), anyList());
    }

    @Test
    void aPersistentSessionIdlePastTheLimitIsSuspendedWithASummaryAndResumedByTheMessage() {
        recorded(MAIN, SessionStatus.ACTIVE, Duration.ofHours(2));

        TurnStart start = lifecycle.beginTurn(MAIN);

        assertEquals(Change.RESUMED, start.change());
        assertTrue(start.idle().toMinutes() >= 119);
        assertEquals(3, start.messages());
        Session saved = stored(MAIN);
        assertEquals(SessionStatus.ACTIVE, saved.status());
        assertEquals("Plan: migrate the schema first.", saved.summary());
        assertTrue(saved.summaryAt() != null);
        assertEquals(List.of(messages), summarized);
        nothingWasRemoved();
    }

    @Test
    void theResumeLineNamesTheIdleTimeAndTheMessagesLoaded() {
        recorded(MAIN, SessionStatus.ACTIVE, Duration.ofMinutes(200));

        String line = lifecycle.beginTurn(MAIN).announcement();

        assertEquals("Resumed the conversation after 3 h 20 min. Summary kept, 3 messages in the conversation.", line);
    }

    @Test
    void aTitledSessionIsNamedInTheResumeLine() {
        Session session = recorded(MAIN, SessionStatus.ACTIVE, Duration.ofHours(2));
        sessions.save(new Session(session.id(), session.kind(), session.status(), session.lifetime(), null,
                "Schema migration", null, null, session.createdAt(), session.lastActivityAt(),
                Instant.now(), null, null, List.of()));

        String line = lifecycle.beginTurn(MAIN).announcement();

        assertTrue(line.startsWith("Resumed \"Schema migration\" after 2 h"), line);
    }

    @Test
    void aFailingSummaryLeavesTheSessionActiveWithItsTranscriptAndRetriesOnTheNextTurn() {
        recorded(MAIN, SessionStatus.ACTIVE, Duration.ofHours(2));
        AtomicInteger attempts = new AtomicInteger();
        summarizer = (previous, history) -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("model timed out");
        };

        TurnStart first = lifecycle.beginTurn(MAIN);
        TurnStart second = lifecycle.beginTurn(MAIN);

        assertEquals(Change.NONE, first.change());
        assertEquals(Change.NONE, second.change());
        assertEquals(2, attempts.get(), "the next turn retries");
        Session saved = stored(MAIN);
        assertEquals(SessionStatus.ACTIVE, saved.status());
        assertNull(saved.summary());
        assertTrue(Duration.between(saved.lastActivityAt(), Instant.now()).toMinutes() >= 119,
                "a failed attempt must not make the session look active");
        nothingWasRemoved();
    }

    @Test
    void aBlankSummaryIsAFailureToo() {
        recorded(MAIN, SessionStatus.ACTIVE, Duration.ofHours(2));
        summarizer = (previous, history) -> "  ";

        TurnStart start = lifecycle.beginTurn(MAIN);

        assertEquals(Change.NONE, start.change());
        assertNull(stored(MAIN).summary());
        nothingWasRemoved();
    }

    @Test
    void aSuspendedSessionResumesWithItsSummaryAndNoNewModelCall() {
        recorded(MAIN, SessionStatus.SUSPENDED, Duration.ofHours(5));

        TurnStart start = lifecycle.beginTurn(MAIN);

        assertEquals(Change.RESUMED, start.change());
        assertTrue(summarized.isEmpty());
        Session saved = stored(MAIN);
        assertEquals(SessionStatus.ACTIVE, saved.status());
        assertEquals("Earlier summary.", saved.summary());
    }

    @Test
    void aSecondSuspensionStartsFromTheSummaryTheFirstKept() {
        Session session = recorded(MAIN, SessionStatus.ACTIVE, Duration.ofHours(2));
        sessions.save(new Session(session.id(), session.kind(), session.status(), session.lifetime(), null, null,
                "First summary.", Instant.now().minus(Duration.ofDays(1)), session.createdAt(),
                session.lastActivityAt(), Instant.now(), null, null, List.of()));

        lifecycle.beginTurn(MAIN);

        assertEquals(List.of("First summary."), previousSummaries);
    }

    @Test
    void anActiveTurnMovesTheLastActivityForwardSoTheSessionIsNotSuspendedUnderUse() {
        recorded(MAIN, SessionStatus.ACTIVE, Duration.ofMinutes(10));

        TurnStart start = lifecycle.beginTurn(MAIN);

        assertEquals(Change.NONE, start.change());
        assertTrue(Duration.between(stored(MAIN).lastActivityAt(), Instant.now()).toSeconds() < 30);
        assertTrue(summarized.isEmpty());
    }

    @Test
    void theMainSessionNobodyRecordedIsJudgedByItsMessagesNotByTheEpoch() {
        lastMessageAgo(MAIN, Duration.ofMinutes(5));

        TurnStart start = lifecycle.beginTurn(MAIN);

        assertEquals(Change.NONE, start.change());
        assertTrue(summarized.isEmpty(), "synthesized timestamps are the epoch and must not read as idle");
        assertEquals(SessionStatus.ACTIVE, stored(MAIN).status());
    }

    @Test
    void theMainSessionNobodyRecordedIsSuspendedWhenItsMessagesAreOld() {
        lastMessageAgo(MAIN, Duration.ofHours(3));

        TurnStart start = lifecycle.beginTurn(MAIN);

        assertEquals(Change.RESUMED, start.change());
        assertEquals("Plan: migrate the schema first.", stored(MAIN).summary());
        nothingWasRemoved();
    }

    @Test
    void aConversationWithNoMessagesHasNothingToSummarize() {
        TurnStart start = lifecycle.beginTurn(MAIN);

        assertEquals(Change.NONE, start.change());
        assertTrue(summarized.isEmpty());
    }

    @Test
    void anEphemeralMainSessionIsArchivedWhenIdleAndTheOwnerIsToldWhy() {
        when(settings.mainLifetime()).thenReturn(Lifetime.EPHEMERAL);
        lastMessageAgo(MAIN, Duration.ofMinutes(90));

        TurnStart start = lifecycle.beginTurn(MAIN);

        assertEquals(Change.EXPIRED, start.change());
        assertEquals("Context reset after 1 h 30 min idle (ephemeral session).", start.announcement());
        verify(transcript).archiveMessages(MAIN);
        assertTrue(summarized.isEmpty());
        assertTrue(sessions.findRecorded(MAIN).isEmpty(), "an ephemeral reset records nothing");
    }

    @Test
    void anEphemeralMainSessionThatIsNotIdleIsLeftAlone() {
        when(settings.mainLifetime()).thenReturn(Lifetime.EPHEMERAL);
        lastMessageAgo(MAIN, Duration.ofMinutes(10));

        assertEquals(Change.NONE, lifecycle.beginTurn(MAIN).change());

        verify(transcript, never()).archiveMessages(anyString());
    }

    @Test
    void aConversationIdThatCannotBeSavedKeepsTheOldReset() {
        String perChat = "discord:42";
        lastMessageAgo(perChat, Duration.ofHours(3));

        TurnStart start = lifecycle.beginTurn(perChat);

        assertEquals(Change.EXPIRED, start.change());
        verify(transcript).archiveMessages(perChat);
        assertTrue(sessions.list().isEmpty());
    }

    @Test
    void unattendedConversationsAndAZeroLimitAreNeverTouched() {
        String crew = ConversationId.crew("0123456789abcdef", "researcher");
        lastMessageAgo(crew, Duration.ofDays(3));
        lastMessageAgo(MAIN, Duration.ofDays(3));

        assertEquals(Change.NONE, lifecycle.beginTurn(crew).change());
        when(config.contextTtlMinutes()).thenReturn(0L);
        assertEquals(Change.NONE, lifecycle.beginTurn(MAIN).change());

        nothingWasRemoved();
        assertTrue(summarized.isEmpty());
        assertTrue(sessions.list().isEmpty());
    }

    @Test
    void aBackgroundTurnNeverSuspendsResumesOrKeepsAPersistentSessionAlive() {
        recorded(MAIN, SessionStatus.ACTIVE, Duration.ofHours(2));
        Instant before = stored(MAIN).lastActivityAt();

        lifecycle.beginBackgroundTurn(MAIN);

        assertTrue(summarized.isEmpty());
        assertEquals(before, stored(MAIN).lastActivityAt());
        nothingWasRemoved();
    }

    @Test
    void aBackgroundTurnStillArchivesAnIdleEphemeralConversation() {
        when(settings.mainLifetime()).thenReturn(Lifetime.EPHEMERAL);
        lastMessageAgo(MAIN, Duration.ofHours(3));

        lifecycle.beginBackgroundTurn(MAIN);

        verify(transcript).archiveMessages(MAIN);
    }

    @Test
    void forgettingTheSummaryKeepsTheSessionActive() {
        recorded(MAIN, SessionStatus.SUSPENDED, Duration.ofHours(5));
        lifecycle.beginTurn(MAIN);
        assertEquals("Earlier summary.", stored(MAIN).summary());

        lifecycle.forgetSummary(MAIN);

        Session saved = stored(MAIN);
        assertNull(saved.summary());
        assertEquals(SessionStatus.ACTIVE, saved.status());
    }

    @Test
    void forgettingTheSummaryOfASessionNobodyRecordedRecordsNothing() {
        lifecycle.forgetSummary(MAIN);

        assertTrue(sessions.findRecorded(MAIN).isEmpty());
    }

    @Test
    void twoMessagesArrivingTogetherSummarizeOnce() throws Exception {
        recorded(MAIN, SessionStatus.ACTIVE, Duration.ofHours(2));
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        summarizer = (previous, history) -> {
            calls.incrementAndGet();
            inside.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "Plan.";
        };
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> lifecycle.beginTurn(MAIN));
            assertTrue(inside.await(5, TimeUnit.SECONDS));
            var second = pool.submit(() -> lifecycle.beginTurn(MAIN));
            Thread.sleep(150);
            release.countDown();
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, calls.get());
        assertFalse(stored(MAIN).summary() == null);
    }
}
