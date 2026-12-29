package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.logging.LogRecord;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.cognition.JournalDays.Outcome;
import dev.omatheusmesmo.qlawkus.dto.JournalSummary;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.logging.CapturedLogs;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

/**
 * A day whose summary fails must not get a journal made of the error, must be on record with the cause class, and
 * must be tried again. The error text used to be stored as the journal, which made the day look done for good and
 * put a provider's message into long-term memory.
 */
class EpisodicConsolidatorFailureTest {

    private static final LocalDate DATE = LocalDate.of(2026, 8, 20);
    private static final String SUMMARY = "The owner shipped the telemetry work.";

    private EpisodicConsolidatorJob job;
    private EpisodicStore episodicStore;
    private FactStore factStore;
    private WorkingMemoryStore workingMemoryStore;
    private ChatModel chatModel;
    private JournalDays days;

    @BeforeEach
    void setUp(@TempDir Path directory) {
        episodicStore = mock(EpisodicStore.class);
        factStore = mock(FactStore.class);
        workingMemoryStore = mock(WorkingMemoryStore.class);
        chatModel = mock(ChatModel.class);
        days = new JournalDays(directory);

        SecretRedactor redactor = mock(SecretRedactor.class);
        when(redactor.redact(anyString()))
                .thenAnswer(call -> call.<String> getArgument(0).replace("sk-live-123456789", "[redacted]"));
        job = new EpisodicConsolidatorJob(AgentMeters.disabled(), chatModel, factStore, workingMemoryStore, episodicStore,
                mock(ActivityLog.class), days, redactor, new OutsideContent(new ToolAccessRegistry(List.of())));
        when(workingMemoryStore.findByDateRange(DATE)).thenReturn(List.<ChatMessage> of(UserMessage.from("hi")));
    }

    @Test
    void aFailingSummaryStoresNoJournalAndNothingForRecall() {
        when(chatModel.chat(anyString())).thenThrow(new RuntimeException("provider says: key sk-secret rejected"));

        String outcome = job.consolidateDate(DATE);

        assertEquals("failed", outcome);
        verify(episodicStore, never()).storeEpisode(any(), anyString(), anyInt());
        verify(factStore, never()).store(anyString(), any());
    }

    @Test
    void aFailedDayIsOnRecordWithTheClassOfTheRootCause() {
        when(chatModel.chat(anyString()))
                .thenThrow(new RuntimeException("wrapper", new SocketTimeoutException("Read timed out")));

        job.consolidateDate(DATE);

        JournalDays.Day day = days.find(DATE).orElseThrow();
        assertEquals(Outcome.FAILED, day.outcome());
        assertEquals("SocketTimeoutException", day.error());
        assertEquals(1, day.attempts());
    }

    @Test
    void theNextRunTriesAFailedDayAgainAndRecordsItOk() {
        when(chatModel.chat(anyString())).thenThrow(new RuntimeException("busy")).thenReturn(SUMMARY);
        when(episodicStore.existsForDate(DATE)).thenReturn(false);
        job.consolidateDate(DATE);

        job.consolidateRetries(LocalDate.of(2026, 8, 21));

        verify(episodicStore).storeEpisode(DATE, SUMMARY, 1);
        assertEquals(Outcome.OK, days.find(DATE).orElseThrow().outcome());
        assertTrue(days.failed().isEmpty());
    }

    @Test
    void aDayIsNotRetriedOnceItsAttemptsAreSpent() {
        when(chatModel.chat(anyString())).thenThrow(new RuntimeException("busy"));
        for (int attempt = 0; attempt < JournalDays.MAX_ATTEMPTS; attempt++) {
            job.consolidateDate(DATE);
        }

        job.consolidateRetries(LocalDate.of(2026, 8, 21));

        verify(chatModel, times(JournalDays.MAX_ATTEMPTS)).chat(anyString());
        assertEquals(1, days.failed().size(), "still visible after the attempts are spent");
    }

    @Test
    void aDayWithNoMessagesIsRecordedEmpty() {
        when(workingMemoryStore.findByDateRange(DATE)).thenReturn(List.of());

        assertEquals("skipped", job.consolidateDate(DATE));

        assertEquals(Outcome.EMPTY, days.find(DATE).orElseThrow().outcome());
    }

    @Test
    void aJournalThatHoldsAnOldErrorIsReplacedByARealSummary() {
        when(episodicStore.existsForDate(DATE)).thenReturn(true);
        when(episodicStore.listJournals()).thenReturn(List.of(new JournalSummary(1L, DATE,
                "Consolidation failed for 2026-08-20: LLM unavailable", 1, Instant.now())));
        when(chatModel.chat(anyString())).thenReturn(SUMMARY);

        assertEquals("stored", job.consolidateDate(DATE));

        verify(episodicStore).deleteForDate(DATE);
        verify(episodicStore).storeEpisode(DATE, SUMMARY, 1);
    }

    @Test
    void aJournalThatCannotBeRemovedIsOnRecordAndTriedAgain() {
        when(episodicStore.existsForDate(DATE)).thenReturn(true);
        when(episodicStore.listJournals()).thenReturn(List.of(new JournalSummary(1L, DATE,
                "Consolidation failed for 2026-08-20: LLM unavailable", 1, Instant.now())));
        when(episodicStore.deleteForDate(DATE)).thenThrow(new UncheckedIOException(new IOException("disk full")));

        assertEquals("failed", job.consolidateDate(DATE));

        JournalDays.Day day = days.find(DATE).orElseThrow();
        assertEquals(Outcome.FAILED, day.outcome());
        assertEquals("IOException", day.error());
        assertEquals(List.of(DATE), days.toRetry());
        verify(chatModel, never()).chat(anyString());
    }

    @Test
    void aSummaryThatCannotBeStoredIsOnRecordAndTriedAgain() {
        when(chatModel.chat(anyString())).thenReturn(SUMMARY);
        doThrow(new UncheckedIOException(new IOException("disk full"))).when(episodicStore)
                .storeEpisode(DATE, SUMMARY, 1);

        assertEquals("failed", job.consolidateDate(DATE));

        JournalDays.Day day = days.find(DATE).orElseThrow();
        assertEquals(Outcome.FAILED, day.outcome());
        assertEquals("IOException", day.error());
        assertEquals(List.of(DATE), days.toRetry());
        verify(factStore, never()).store(anyString(), any());
    }

    @Test
    void theFailureLineNamesTheCauseAndCarriesNoPromptOrSecret() {
        when(chatModel.chat(anyString()))
                .thenThrow(new RuntimeException("wrapper", new SocketTimeoutException("key sk-live-123456789 timed out")));

        try (CapturedLogs logs = new CapturedLogs()) {
            job.consolidateDate(DATE);

            LogRecord failure = logs.warnings().stream()
                    .filter(record -> record.getMessage().contains("Failed to summarize"))
                    .findFirst().orElseThrow();
            assertTrue(failure.getMessage().contains("SocketTimeoutException"), failure.getMessage());
            assertFalse(failure.getMessage().contains("hi"), "the messages stay out of the log");
            assertFalse(failure.getMessage().contains("sk-live-123456789"), failure.getMessage());
            assertEquals(null, failure.getThrown(), "the cause is unwrapped into the line, not left to a stack trace");
        }
    }

    @Test
    void consolidatingYesterdayAlsoRetriesTheDaysThatFailed() {
        LocalDate yesterday = LocalDate.now(ZoneOffset.UTC).minusDays(1);
        when(workingMemoryStore.findByDateRange(yesterday)).thenReturn(List.of());
        when(chatModel.chat(anyString())).thenThrow(new RuntimeException("busy")).thenReturn(SUMMARY);
        job.consolidateDate(DATE);

        job.consolidateNow();

        verify(episodicStore).storeEpisode(DATE, SUMMARY, 1);
    }
}
