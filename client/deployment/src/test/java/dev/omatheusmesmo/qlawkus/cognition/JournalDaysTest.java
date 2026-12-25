package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.cognition.JournalDays.Outcome;

class JournalDaysTest {

    private static final LocalDate DAY = LocalDate.of(2026, 8, 20);

    @TempDir
    Path directory;

    @Test
    void aRecordSurvivesARestart() {
        new JournalDays(directory).record(DAY, Outcome.FAILED, "SocketTimeoutException");

        JournalDays.Day day = new JournalDays(directory).find(DAY).orElseThrow();

        assertEquals(Outcome.FAILED, day.outcome());
        assertEquals("SocketTimeoutException", day.error());
        assertEquals(1, day.attempts());
    }

    @Test
    void everyFailureOfADayCountsAndASuccessStartsTheCountAgain() {
        JournalDays days = new JournalDays(directory);
        days.record(DAY, Outcome.FAILED, "a");
        days.record(DAY, Outcome.FAILED, "b");
        assertEquals(2, days.find(DAY).orElseThrow().attempts());

        days.record(DAY, Outcome.OK, "");

        assertEquals(0, days.find(DAY).orElseThrow().attempts());
        assertTrue(days.failed().isEmpty());
    }

    @Test
    void aDayWhoseAttemptsAreSpentIsStillFailedButNotRetried() {
        JournalDays days = new JournalDays(directory);
        for (int i = 0; i < JournalDays.MAX_ATTEMPTS; i++) {
            days.record(DAY, Outcome.FAILED, "busy");
        }

        assertEquals(1, days.failed().size());
        assertEquals(List.of(), days.toRetry());
    }

    @Test
    void anUnreadableFileIsTreatedAsEmptyInsteadOfStoppingTheJob() throws Exception {
        Files.writeString(directory.resolve(JournalDays.FILE_NAME), "{ not json");

        JournalDays days = new JournalDays(directory);

        assertTrue(days.failed().isEmpty());
        days.record(DAY, Outcome.OK, "");
        assertEquals(Outcome.OK, days.find(DAY).orElseThrow().outcome());
    }

    @Test
    void oneUnreadableEntryDoesNotDropTheOthers() throws Exception {
        String json = """
                {"version":1,"days":[
                  {"date":"2026-08-19","outcome":"failed","error":"SocketTimeoutException","attempts":2,"updatedAt":"2026-08-20T01:00:00Z"},
                  {"date":"not-a-date","outcome":"failed","error":"X","attempts":1,"updatedAt":"2026-08-20T01:00:00Z"},
                  {"date":"2026-08-18","outcome":"failed","error":"IOException","attempts":1,"updatedAt":"2026-08-20T01:00:00Z"}
                ]}
                """;
        Files.writeString(directory.resolve(JournalDays.FILE_NAME), json);

        List<LocalDate> failed = new JournalDays(directory).failed().stream().map(JournalDays.Day::date).toList();

        assertEquals(List.of(LocalDate.of(2026, 8, 18), LocalDate.of(2026, 8, 19)), failed);
        assertEquals(2, new JournalDays(directory).find(LocalDate.of(2026, 8, 19)).orElseThrow().attempts());
    }

    @Test
    void theFileKeepsItsDocumentedLayout() throws Exception {
        new JournalDays(directory).record(DAY, Outcome.FAILED, "SocketTimeoutException");

        String text = Files.readString(directory.resolve(JournalDays.FILE_NAME));

        assertTrue(text.contains("\"version\" : 1"), text);
        assertTrue(text.contains("\"date\" : \"2026-08-20\""), text);
        assertTrue(text.contains("\"outcome\" : \"failed\""), text);
        assertTrue(text.contains("\"error\" : \"SocketTimeoutException\""), text);
    }
}
