package dev.omatheusmesmo.qlawkus.autonomy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class AutonomyPauseTest {

    private static final Instant NOON = Instant.parse("2027-01-02T12:00:00Z");

    @TempDir
    Path root;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final List<AutonomyChanged> changes = new ArrayList<>();
    private boolean spent;

    @Test
    void workIsOnUntilTheOwnerPausesIt() {
        AutonomyPause pause = at(NOON);

        assertFalse(pause.holds(AutonomySource.HEARTBEAT));
        assertTrue(pause.pause());

        assertTrue(pause.holds(AutonomySource.HEARTBEAT));
        assertEquals(new AutonomyStatus(true, NOON, false, Map.of("heartbeat", 1L)), pause.status());
        assertEquals(List.of(new AutonomyChanged(true)), changes);
    }

    @Test
    void askingForWhatIsAlreadySoTellsNobody() {
        AutonomyPause pause = at(NOON);

        assertTrue(pause.resume());
        assertTrue(Files.notExists(root.resolve(AutonomyPause.FILE_NAME)));
        pause.pause();
        pause.pause();
        pause.resume();
        pause.resume();

        assertEquals(List.of(new AutonomyChanged(true), new AutonomyChanged(false)), changes);
    }

    @Test
    void aPauseSurvivesARestartAndSoDoesItsEnd() {
        at(NOON).pause();

        AutonomyPause restarted = at(NOON.plusSeconds(60));
        assertTrue(restarted.paused());
        assertEquals(NOON, restarted.status().since());
        assertTrue(restarted.resume());

        assertFalse(at(NOON.plusSeconds(120)).paused());
        assertEquals(List.of(new AutonomyChanged(true), new AutonomyChanged(false)), changes);
    }

    @Test
    void pausingTwiceKeepsTheFirstTimeAndTheCounts() {
        at(NOON).pause();
        AutonomyPause pause = at(NOON.plusSeconds(60));
        pause.holds(AutonomySource.SCHEDULED_TASK);

        pause.pause();

        assertEquals(new AutonomyStatus(true, NOON, false, Map.of("scheduled-task", 1L)), pause.status());
    }

    @Test
    void aNewPauseStartsCountingFromZero() {
        AutonomyPause pause = at(NOON);
        pause.pause();
        pause.holds(AutonomySource.CREW);
        pause.resume();

        pause.pause();

        assertEquals(Map.of(), pause.status().skipped());
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "{", "[]", "{\"paused\":\"no\",\"since\":\"2027-01-02T12:00:00Z\"}", "{\"paused\":false}" })
    void aStateThatCannotBeReadCountsAsPausedUntilTheOwnerDecides(String content) throws IOException {
        Files.writeString(root.resolve(AutonomyPause.FILE_NAME), content);

        AutonomyPause pause = at(NOON);

        assertTrue(pause.paused());
        assertTrue(pause.status().unreadable());
        assertTrue(pause.resume());
        assertFalse(at(NOON).paused());
    }

    @Test
    void aPauseThatCannotBeSavedHoldsAndSaysSoButAResumeDoesNotHappen() throws IOException {
        Path file = Files.writeString(root.resolve("taken"), "").resolve(AutonomyPause.FILE_NAME);
        AutonomyPause pause = new AutonomyPause(file, Clock.fixed(NOON, ZoneOffset.UTC), new AgentMeters(meters),
                changes::add, () -> false);

        assertFalse(pause.pause());
        assertTrue(pause.paused());

        assertFalse(pause.resume());
        assertTrue(pause.paused());
        assertEquals(List.of(new AutonomyChanged(true)), changes);
    }

    @Test
    void theMetersShowThePauseAndWhatItHeld() {
        AutonomyPause pause = at(NOON);
        pause.pause();
        pause.holds(AutonomySource.ROUTINE);

        assertEquals(1, meters.get(AgentMeters.AUTONOMY_PAUSED).gauge().value());
        assertEquals(1, meters.get(AgentMeters.AUTONOMY_SKIPPED).tag("source", "routine").counter().count());
        pause.resume();
        assertEquals(0, meters.get(AgentMeters.AUTONOMY_PAUSED).gauge().value());
    }

    @Test
    void theStartupReportWarnsAboutAPauseThatIsStillOn() {
        AutonomyPause pause = at(NOON);
        assertEquals("state=running", AutonomyDiagnostics.line(pause.status()).summary());
        pause.pause();

        DiagnosticLine line = AutonomyDiagnostics.line(pause.status());

        assertEquals("state=paused since=" + NOON, line.summary());
        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertTrue(line.action().contains("/pause off"), line.action());
    }

    @ParameterizedTest
    @CsvSource({ "/pause,true", "' /PAUSE off ',true", "/pause later,true", "/pauses,false", "please /pause,false",
            "pause,false" })
    void onlyAMessageThatStartsWithTheCommandIsClaimed(String text, boolean claimed) {
        assertEquals(claimed, new PauseCommand(at(NOON)).claims(text));
    }

    @Test
    void theOwnerPausesAsksAndResumesFromTheChat() {
        AutonomyPause pause = at(NOON);
        PauseCommand command = new PauseCommand(pause);

        assertTrue(command.handle("/pause").startsWith("Autonomous work is paused."));
        pause.holds(AutonomySource.SCHEDULED_TASK);
        assertEquals("Autonomous work is paused since " + NOON
                + ". Write /pause off to let it run. Did not start: scheduled-task 1.", command.handle("/pause status"));
        assertTrue(command.handle("/pause tomorrow").startsWith("Usage:"));
        assertTrue(pause.paused());

        assertEquals("Autonomous work is on again. Did not start: scheduled-task 1. They are not run now. "
                + "A one-time task that came due is listed as missed.", command.handle("/pause OFF"));
        assertFalse(pause.paused());
        assertTrue(command.handle("/pause off").startsWith("Autonomous work is on."));
    }

    @Test
    void theSpendingLimitHoldsTheSameWorkAndIsNotAPauseOfTheOwner() {
        AutonomyPause pause = at(NOON);
        spent = true;

        assertTrue(pause.holds(AutonomySource.ROUTINE));
        assertTrue(pause.closed());
        assertFalse(pause.paused());

        spent = false;
        assertFalse(pause.holds(AutonomySource.ROUTINE));
    }

    private AutonomyPause at(Instant now) {
        return new AutonomyPause(root.resolve(AutonomyPause.FILE_NAME), Clock.fixed(now, ZoneOffset.UTC),
                new AgentMeters(meters), changes::add, () -> spent);
    }
}
