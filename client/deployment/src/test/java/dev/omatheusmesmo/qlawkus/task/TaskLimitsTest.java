package dev.omatheusmesmo.qlawkus.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.IntStream;

import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyGate;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.TasksConfig;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.usage.SpendLimitReachedException;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class TaskLimitsTest {

    private static final String MEMORY = "telegram:42";
    private static final TaskDestination CHAT = new TaskDestination("telegram", "42");
    private static final String RECURRING = "0 0 9 * * ? 2099";
    private static final Instant EVENING = Instant.parse("2027-01-02T02:59:00Z");
    private static final Instant AFTER_MIDNIGHT = Instant.parse("2027-01-02T03:01:00Z");

    @TempDir
    Path directory;

    @Inject
    Scheduler scheduler;

    private final AgentRunner agent = mock(AgentRunner.class);
    private final Clock clock = mock(Clock.class);
    private final TasksConfig limits = mock(TasksConfig.class);
    private final ActivityLog activity = mock(ActivityLog.class);
    @SuppressWarnings("unchecked")
    private final Event<ScheduledTaskFailedEvent> failures = mock(Event.class);
    private DynamicTaskScheduler tasks;
    private String id;

    @BeforeEach
    void aRecurringTask() {
        at(EVENING);
        doReturn(clock).when(clock).withZone(any());
        when(clock.getZone()).thenReturn(ZoneId.of("America/Sao_Paulo"));
        when(limits.maxRunsPerDay()).thenReturn(2);
        when(limits.pauseAfterFailures()).thenReturn(3);
        when(agent.chat(any(), any())).thenReturn("done");
        tasks = started();
        id = tasks.create(MEMORY, CHAT, "stretch", RECURRING).task().id();
    }

    @AfterEach
    void removeIt() {
        tasks.cancel(id);
    }

    @Test
    void aFiringPastTheDailyLimitIsSkippedUntilMidnightOfTheAgent() {
        fire(4);
        verify(agent, times(2)).chat(any(), any());
        assertEquals(List.of("queued", "queued", "skipped"), outcomes(3));

        at(AFTER_MIDNIGHT);
        fire(1);

        verify(agent, times(3)).chat(any(), any());
    }

    @Test
    void aRestartDoesNotForgetTheRunsOfTheDay() {
        fire(2);

        restart();
        fire(1);

        verify(agent, times(2)).chat(any(), any());
    }

    @Test
    void aTaskThatKeepsFailingIsPausedWithOneNoticeAndStaysPausedAfterARestart() {
        when(limits.maxRunsPerDay()).thenReturn(0);
        doThrow(new IllegalStateException("the secret reason")).when(agent).chat(any(), any());

        fire(2);
        restart();
        fire(3);

        verify(agent, times(3)).chat(any(), any());
        assertEquals(TaskStatus.PAUSED, current().status());
        assertNull(scheduler.getScheduledJob(id));
        ArgumentCaptor<ScheduledTaskFailedEvent> sent = ArgumentCaptor.forClass(ScheduledTaskFailedEvent.class);
        verify(failures, times(3)).fireAsync(sent.capture());
        assertEquals(List.of(0, 0, 3), sent.getAllValues().stream().map(ScheduledTaskFailedEvent::pausedAfter).toList());
        assertEquals("IllegalStateException", sent.getValue().errorType());

        restart();

        assertEquals(TaskStatus.PAUSED, current().status());
        assertNull(scheduler.getScheduledJob(id));
    }

    @Test
    void aGoodRunForgivesTheFailuresBeforeIt() {
        when(limits.maxRunsPerDay()).thenReturn(0);
        when(agent.chat(any(), any())).thenThrow(new IllegalStateException()).thenThrow(new IllegalStateException())
                .thenReturn("done").thenThrow(new IllegalStateException()).thenThrow(new IllegalStateException())
                .thenReturn("done");

        fire(5);

        assertEquals(TaskStatus.ACTIVE, current().status());
        assertEquals(2, current().runs().failures());
    }

    @Test
    void theOwnerResumesAPausedTaskWithACleanCount() {
        when(limits.maxRunsPerDay()).thenReturn(0);
        doThrow(new IllegalStateException()).when(agent).chat(any(), any());
        fire(3);

        TaskView resumed = tasks.resume(id).orElseThrow();

        assertNotNull(resumed.nextFire());
        assertEquals(TaskStatus.ACTIVE, current().status());
        assertEquals(0, current().runs().failures());
        assertTrue(tasks.resume(id).isEmpty());
        restart();
        assertEquals(TaskStatus.ACTIVE, current().status());
    }

    @Test
    void aRunThatTheSpendingLimitRefusesIsSkippedAndIsNotAFailure() {
        when(limits.maxRunsPerDay()).thenReturn(0);
        doThrow(new SpendLimitReachedException("the limit is reached")).when(agent).chat(any(), any());

        fire(4);

        assertEquals(TaskStatus.ACTIVE, current().status());
        assertEquals(0, current().runs().failures());
        assertEquals(List.of("skipped", "skipped", "skipped", "skipped"), outcomes(4));
        verifyNoInteractions(failures);
    }

    @Test
    void zeroMeansNoLimit() {
        when(limits.maxRunsPerDay()).thenReturn(0);
        when(limits.pauseAfterFailures()).thenReturn(0);
        doThrow(new IllegalStateException()).when(agent).chat(any(), any());

        fire(30);

        verify(agent, times(30)).chat(any(), any());
        assertEquals(TaskStatus.ACTIVE, current().status());
    }

    private void at(Instant now) {
        when(clock.instant()).thenReturn(now);
    }

    private void fire(int count) {
        IntStream.range(0, count).forEach(ignored -> tasks.fire(id));
    }

    private ScheduledTask current() {
        return tasks.list().getFirst().task();
    }

    private List<String> outcomes(int count) {
        ArgumentCaptor<ActivityEntry> entries = ArgumentCaptor.forClass(ActivityEntry.class);
        verify(activity, times(count)).record(entries.capture());
        return entries.getAllValues().stream().map(ActivityEntry::outcome).toList();
    }

    private void restart() {
        scheduler.unscheduleJob(id);
        tasks = started();
        tasks.restore();
    }

    @SuppressWarnings("unchecked")
    private DynamicTaskScheduler started() {
        AgentConfig config = mock(AgentConfig.class);
        when(config.timezone()).thenReturn("America/Sao_Paulo");
        return new DynamicTaskScheduler(scheduler, agent, mock(ConversationLifecycle.class), new AgentDeliveryContext(),
                mock(Event.class), failures, config, new MarkdownScheduledTaskStore(directory), mock(TaskAudit.class),
                activity, () -> null, new ConversationTurnGate(), AutonomyGate.OPEN, limits, clock);
    }
}
