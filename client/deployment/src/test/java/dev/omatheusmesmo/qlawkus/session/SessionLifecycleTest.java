package dev.omatheusmesmo.qlawkus.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.session.SessionLifecycle.Change;
import dev.omatheusmesmo.qlawkus.session.SessionLifecycle.TurnStart;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSessionStore;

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
    private final List<Runnable> background = new ArrayList<>();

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
        lifecycle = new SessionLifecycle(config, transcript, sessions,
                (previous, history) -> summarizer.summarize(previous, history), mock(TaskLedgers.class),
                mock(PermissionService.class), new SessionMailbox(sessions), background::add);
    }

    private void finishSummaries() {
        List<Runnable> waiting = List.copyOf(background);
        background.clear();
        waiting.forEach(Runnable::run);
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
    void aPersistentSessionIdlePastTheLimitResumesBeforeItsSummaryIsWritten() {
        recorded(MAIN, SessionStatus.ACTIVE, Duration.ofHours(2));

        TurnStart start = lifecycle.beginTurn(MAIN);

        assertEquals(Change.RESUMED, start.change());
        assertTrue(start.idle().toMinutes() >= 119);
        assertEquals(3, start.messages());
        assertTrue(summarized.isEmpty(), "the owner's message must not wait for the summary");
        assertNull(stored(MAIN).summary());

        finishSummaries();

        Session saved = stored(MAIN);
        assertEquals(SessionStatus.ACTIVE, saved.status());
        assertEquals("Plan: migrate the schema first.", saved.summary());
        assertTrue(saved.summaryAt() != null);
        assertEquals(List.of(messages), summarized);
        nothingWasRemoved();
    }

    @Test
    void aResetWhileTheSummaryIsBeingWrittenIsNotUndoneByIt() {
        recorded(MAIN, SessionStatus.ACTIVE, Duration.ofHours(2));
        lifecycle.beginTurn(MAIN);

        lifecycle.forgetSummary(MAIN);
        finishSummaries();

        assertNull(stored(MAIN).summary());
    }

    @Test
    void aSessionClosedWhileItsSummaryIsBeingWrittenStaysClosed() {
        recorded(MAIN, SessionStatus.ACTIVE, Duration.ofHours(2));
        lifecycle.beginTurn(MAIN);

        sessions.save(stored(MAIN).closed("owner", Instant.now()));
        finishSummaries();

        assertEquals(SessionStatus.CLOSED, stored(MAIN).status());
        assertNull(stored(MAIN).summary());
    }

    @Test
    void theSummaryKeepsTheActivityOfTheTurnsThatRanMeanwhile() {
        recorded(MAIN, SessionStatus.ACTIVE, Duration.ofHours(2));
        lifecycle.beginTurn(MAIN);
        lifecycle.beginTurn(MAIN);
        Instant active = stored(MAIN).lastActivityAt();

        finishSummaries();

        assertEquals(active, stored(MAIN).lastActivityAt());
        assertEquals("Plan: migrate the schema first.", stored(MAIN).summary());
    }

    @Test
    void anExecutorThatRefusesTheSummaryDoesNotStopTheTurn() {
        recorded(MAIN, SessionStatus.ACTIVE, Duration.ofHours(2));
        SessionLifecycle refusing = new SessionLifecycle(config, transcript, sessions, summarizer,
                mock(TaskLedgers.class), mock(PermissionService.class), new SessionMailbox(sessions), task -> {
                    throw new RejectedExecutionException("shutting down");
                });

        assertEquals(Change.RESUMED, refusing.beginTurn(MAIN).change());
    }

    @Test
    void theResumeLineNamesTheIdleTimeAndTheMessagesLoaded() {
        recorded(MAIN, SessionStatus.ACTIVE, Duration.ofMinutes(200));

        String line = lifecycle.beginTurn(MAIN).announcement();

        assertEquals("Resumed the conversation after 3 h 20 min. 3 messages in the conversation.", line);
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
    void aFailingSummaryLeavesTheTranscriptAloneAndIsTriedAgainAfterTheNextPauseOnly() {
        recorded(MAIN, SessionStatus.ACTIVE, Duration.ofHours(2));
        AtomicInteger attempts = new AtomicInteger();
        summarizer = (previous, history) -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("model timed out");
        };

        TurnStart first = lifecycle.beginTurn(MAIN);
        finishSummaries();
        TurnStart second = lifecycle.beginTurn(MAIN);
        finishSummaries();

        assertEquals(Change.RESUMED, first.change());
        assertEquals(Change.NONE, second.change());
        assertEquals(1, attempts.get(), "a summary that fails is not asked for on every message");
        assertEquals(SessionStatus.ACTIVE, stored(MAIN).status());
        assertNull(stored(MAIN).summary());
        nothingWasRemoved();

        Instant now = Instant.now();
        sessions.save(stored(MAIN).touched(now.minus(Duration.ofHours(2))).titled("Paused again", now.plusMillis(1)));
        lifecycle.beginTurn(MAIN);
        finishSummaries();
        assertEquals(2, attempts.get(), "the next pause tries again");
    }

    @Test
    void aBlankSummaryIsAFailureTooAndKeepsTheEarlierOne() {
        Session session = recorded(MAIN, SessionStatus.ACTIVE, Duration.ofHours(2));
        sessions.save(new Session(session.id(), session.kind(), session.status(), session.lifetime(), null, null,
                "First summary.", Instant.now().minus(Duration.ofDays(1)), session.createdAt(),
                session.lastActivityAt(), Instant.now(), null, null, List.of()));
        summarizer = (previous, history) -> "  ";

        lifecycle.beginTurn(MAIN);
        finishSummaries();

        assertEquals("First summary.", stored(MAIN).summary());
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
        finishSummaries();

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
        finishSummaries();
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
        AtomicInteger asked = new AtomicInteger();
        SessionLifecycle shared = new SessionLifecycle(config, transcript, sessions, summarizer,
                mock(TaskLedgers.class), mock(PermissionService.class), new SessionMailbox(sessions),
                task -> asked.incrementAndGet());
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> {
                go.await();
                return shared.beginTurn(MAIN);
            });
            var second = pool.submit(() -> {
                go.await();
                return shared.beginTurn(MAIN);
            });
            go.countDown();
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, asked.get());
    }
}
