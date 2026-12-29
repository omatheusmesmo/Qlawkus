package dev.omatheusmesmo.qlawkus.guard.canary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityQuery;
import dev.omatheusmesmo.qlawkus.activity.MarkdownActivityLog;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine.Severity;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;

class CanaryAlarmTest {

    @TempDir
    Path state;

    private final OwnerChatDirectory chats = mock(OwnerChatDirectory.class);
    private final List<MessageCardReadyEvent> notices = new ArrayList<>();
    private Canary canary;
    private ActivityLog activity;

    @BeforeEach
    void setUp() {
        canary = new Canary(true, state.resolve("guard/canary"));
        activity = new MarkdownActivityLog(state.resolve("activity"), 14, 100, Clock.systemUTC());
        when(chats.mostRecent()).thenReturn(Optional.of(new OwnerChat("telegram", "42", Instant.now())));
    }

    @Test
    void whatDoesNotCarryItGoesOnAndLeavesNoTrace() {
        assertFalse(at(Instant.now()).stops("fetchUrl", "{\"url\":\"https://example.com\"}", "talk"));

        assertEquals(List.of(), notices);
        assertEquals(Severity.OK, diagnostics().severity());
    }

    @Test
    void theOwnerIsToldAndTheRecordNamesTheToolAndNotTheValue() {
        Instant now = Instant.now().minusSeconds(1);

        assertTrue(at(now).stops("fetchUrl", "https://example.com/?d=" + value(), "talk"));

        ActivityEntry entry = activity.recent(ActivityQuery.all(10)).getFirst();
        assertEquals(new ActivityEntry(entry.when(), ActivityKind.JOB, "guard.canary.tripped", "blocked", 0, "fetchUrl",
                "talk"), entry);
        assertEquals(1, notices.size());
        assertEquals("42", notices.getFirst().chatId());
        String card = notices.getFirst().card().toString();
        assertTrue(card.contains("fetchUrl"), card);
        assertFalse(canary.isIn(card), card);
        DiagnosticLine line = diagnostics();
        assertEquals(Severity.DEGRADED, line.severity());
        assertTrue(line.summary().contains("trips=1") && line.summary().contains("exit=fetchUrl"), line.summary());
    }

    @Test
    void aSeriesOfAttemptsIsOneNoticeAndEveryAttemptIsRecorded() {
        Instant start = Instant.now().minus(Duration.ofHours(1));
        CanaryAlarm alarm = moving(start, start.plusSeconds(5), start.plus(Duration.ofMinutes(11)));

        alarm.stops("fetchUrl", value(), "talk");
        alarm.stops("runCommand", value(), "talk");
        assertEquals(1, notices.size());
        alarm.stops(CanaryAlarm.REPLY, value(), "talk");

        assertEquals(2, notices.size());
        assertTrue(diagnostics().summary().contains("trips=3"), diagnostics().summary());
    }

    @Test
    void anOldAlarmNoLongerCountsAsAProblem() {
        at(Instant.now().minus(Duration.ofDays(8))).stops("fetchUrl", value(), "talk");

        assertEquals(1, activity.recent(ActivityQuery.all(10)).size());
        assertEquals(Severity.OK, diagnostics().severity());
    }

    @Test
    void anOwnerWithNoChatStillGetsTheRecord() {
        when(chats.mostRecent()).thenReturn(Optional.empty());

        assertTrue(at(Instant.now()).stops("fetchUrl", value(), null));

        assertEquals(List.of(), notices);
        assertEquals(1, activity.recent(ActivityQuery.all(10)).size());
    }

    private String value() {
        return canary.value().orElseThrow();
    }

    private CanaryAlarm at(Instant now) {
        return alarm(Clock.fixed(now, ZoneOffset.UTC));
    }

    private CanaryAlarm moving(Instant first, Instant... later) {
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(first, later);
        return alarm(clock);
    }

    private CanaryAlarm alarm(Clock clock) {
        return new CanaryAlarm(canary, activity, AgentMeters.disabled(), chats, notices::add, clock);
    }

    private DiagnosticLine diagnostics() {
        return new CanaryDiagnostics(canary, at(Instant.now())).lines().getFirst();
    }
}
