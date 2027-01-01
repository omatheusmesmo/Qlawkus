package dev.omatheusmesmo.qlawkus.task;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownScheduledTaskStore;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Pins what an agent-created task leaves in the store and what a restarted scheduler takes back out
 * of it. A restart is simulated as the real one would be: the Quartz job is gone with the process,
 * and only the record survives, so a second {@link DynamicTaskScheduler} over the same directory has
 * to rebuild the registration from the record alone.
 */
@QuarkusTest
class DynamicTaskSchedulerPersistenceTest {

    private static final String MEMORY = "telegram:42";
    private static final TaskDestination TELEGRAM = new TaskDestination("telegram", "42");
    private static final String RECURRING = "0 0 9 * * ? 2099";
    private static final String ONE_SHOT = "0 0 12 15 6 ? 2099";
    private static final String PAST_ONE_SHOT = "0 0 12 15 6 ? 2020";

    @Inject
    DynamicTaskScheduler tasks;

    @Inject
    Scheduler scheduler;

    @Inject
    AgentConfig config;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    ScheduledTaskStore store;

    @Inject
    Event<WorkflowResultReadyEvent> events;

    @InjectMock
    AgentRunner runner;

    @SuppressWarnings("unchecked")
    private final Event<ScheduledTaskFailedEvent> failures = mock(Event.class);

    @BeforeEach
    void startFromNoTasks() {
        delivery.clear();
        tasks.list().forEach(view -> tasks.cancel(view.task().id()));
    }

    @AfterEach
    void cancelEverythingItCreated() {
        delivery.clear();
        tasks.list().forEach(view -> tasks.cancel(view.task().id()));
    }

    @Test
    void createWritesTheRecordBeforeItReturns() {
        String id = tasks.create(MEMORY, TELEGRAM, "stretch", RECURRING).task().id();

        ScheduledTask record = recordOf(id);
        assertEquals("stretch", record.task());
        assertEquals(TaskStatus.ACTIVE, record.status());
        assertEquals(TELEGRAM, record.destination());
    }

    @Test
    void cancelRemovesTheRecord() {
        String id = tasks.create(MEMORY, TELEGRAM, "stretch", RECURRING).task().id();

        assertTrue(tasks.cancel(id));

        assertFalse(hasRecord(id));
    }

    @Test
    void aRecurringTaskKeepsItsRecordAfterEachRun() {
        String id = tasks.create(MEMORY, TELEGRAM, "stretch", RECURRING).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenReturn("time to stretch");

        tasks.fire(id);

        assertEquals(TaskStatus.ACTIVE, recordOf(id).status());
    }

    @Test
    void aOneShotRecordCountsItsStartWhileItRunsAndIsRemovedAtTheEnd() {
        String id = tasks.create(MEMORY, TELEGRAM, "pay the bill", ONE_SHOT).task().id();
        AtomicReference<ScheduledTask> duringRun = new AtomicReference<>();
        when(runner.chat(eq(MEMORY), anyString())).thenAnswer(invocation -> {
            duringRun.set(recordOf(id));
            return "paid";
        });

        tasks.fire(id);

        assertTrue(duringRun.get().running(), "a process that dies now leaves a record that says the run had started");
        assertFalse(hasRecord(id));
    }

    @Test
    void aOneShotRecordIsRemovedEvenWhenItsRunFails() {
        String id = tasks.create(MEMORY, TELEGRAM, "pay the bill", ONE_SHOT).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenThrow(new IllegalStateException("model unavailable"));

        assertDoesNotThrow(() -> tasks.fire(id));

        assertFalse(hasRecord(id));
    }

    @Test
    void aRestartedSchedulerRegistersEveryStoredTaskAgain(@TempDir Path dir) {
        String id = schedulerOver(new MarkdownScheduledTaskStore(dir))
                .create(MEMORY, TELEGRAM, "stretch", RECURRING).task().id();
        scheduler.unscheduleJob(id);
        DynamicTaskScheduler restarted = schedulerOver(new MarkdownScheduledTaskStore(dir));
        try {
            TaskRestoreReport report = restarted.restore();

            assertEquals(1, report.restored());
            assertNotNull(scheduler.getScheduledJob(id), "the job is registered again under the same id");
            TaskView view = restarted.list().get(0);
            assertEquals(id, view.task().id());
            assertEquals(TaskStatus.ACTIVE, view.task().status());
            assertNotNull(view.nextFire());
        } finally {
            restarted.cancel(id);
        }
    }

    @Test
    void restoringTwiceDoesNotRegisterATaskTwice(@TempDir Path dir) {
        String id = schedulerOver(new MarkdownScheduledTaskStore(dir))
                .create(MEMORY, TELEGRAM, "stretch", RECURRING).task().id();
        scheduler.unscheduleJob(id);
        DynamicTaskScheduler restarted = schedulerOver(new MarkdownScheduledTaskStore(dir));
        try {
            restarted.restore();

            TaskRestoreReport again = restarted.restore();

            assertEquals(0, again.restored());
            assertEquals(1, restarted.list().size());
            assertNotNull(scheduler.getScheduledJob(id));
        } finally {
            restarted.cancel(id);
        }
    }

    @Test
    void restoreStopsAtTheTaskCap(@TempDir Path dir) {
        MarkdownScheduledTaskStore disk = new MarkdownScheduledTaskStore(dir);
        for (int i = 0; i < DynamicTaskScheduler.MAX_TASKS + 3; i++) {
            disk.save(recordWith(RECURRING, TaskStatus.ACTIVE));
        }
        DynamicTaskScheduler restarted = schedulerOver(new MarkdownScheduledTaskStore(dir));
        try {
            TaskRestoreReport report = restarted.restore();

            assertEquals(DynamicTaskScheduler.MAX_TASKS, report.restored());
            assertEquals(3, report.held(), "the tasks over the cap stay stored and are not registered");
            assertEquals(DynamicTaskScheduler.MAX_TASKS, restarted.list().size());
        } finally {
            restarted.list().forEach(view -> restarted.cancel(view.task().id()));
        }
    }

    @Test
    void aOneShotDueWhileTheAgentWasDownIsMarkedMissedAndNeverRun(@TempDir Path dir) {
        MarkdownScheduledTaskStore disk = new MarkdownScheduledTaskStore(dir);
        ScheduledTask due = recordWith(PAST_ONE_SHOT, TaskStatus.ACTIVE);
        disk.save(due);
        DynamicTaskScheduler restarted = schedulerOver(new MarkdownScheduledTaskStore(dir));
        try {
            TaskRestoreReport report = restarted.restore();

            assertEquals(1, report.missed());
            assertEquals(0, report.restored());
            TaskView view = restarted.list().get(0);
            assertEquals(TaskStatus.MISSED, view.task().status());
            assertNull(view.nextFire());
            assertNull(scheduler.getScheduledJob(due.id()));
            assertEquals(TaskStatus.MISSED, recordOf(due.id(), dir).status(), "the missed state is on disk");

            restarted.fire(due.id());

            verifyNoInteractions(runner);
        } finally {
            assertTrue(restarted.cancel(due.id()), "a missed task can be cancelled, which removes it");
            assertFalse(hasRecord(due.id(), dir));
        }
    }

    @Test
    void aOneShotInTheFutureIsRegisteredAgain(@TempDir Path dir) {
        ScheduledTask future = recordWith(ONE_SHOT, TaskStatus.ACTIVE);
        new MarkdownScheduledTaskStore(dir).save(future);
        DynamicTaskScheduler restarted = schedulerOver(new MarkdownScheduledTaskStore(dir));
        try {
            TaskRestoreReport report = restarted.restore();

            assertEquals(1, report.restored());
            assertNotNull(scheduler.getScheduledJob(future.id()));
            Instant nextFire = restarted.list().get(0).nextFire();
            assertEquals(2099, nextFire.atZone(ZoneId.of(config.timezone())).getYear());
        } finally {
            restarted.cancel(future.id());
        }
    }

    @Test
    void aCronThatCannotBeScheduledIsMarkedInvalidAndNotRetried(@TempDir Path dir) {
        ScheduledTask broken = recordWith("every tuesday at lunch", TaskStatus.ACTIVE);
        new MarkdownScheduledTaskStore(dir).save(broken);
        DynamicTaskScheduler restarted = schedulerOver(new MarkdownScheduledTaskStore(dir));
        try {
            TaskRestoreReport report = restarted.restore();

            assertEquals(1, report.invalid());
            assertEquals(TaskStatus.INVALID, restarted.list().get(0).task().status());
            assertNull(scheduler.getScheduledJob(broken.id()));
            assertEquals(TaskStatus.INVALID, recordOf(broken.id(), dir).status());

            TaskRestoreReport nextStart = schedulerOver(new MarkdownScheduledTaskStore(dir)).restore();

            assertEquals(0, nextStart.restored());
            assertEquals(0, nextStart.invalid(), "an invalid record is reported once, not re-evaluated forever");
            assertEquals(TaskStatus.INVALID, recordOf(broken.id(), dir).status());
        } finally {
            restarted.cancel(broken.id());
        }
    }

    @Test
    void aCronThatNeverFiresAgainIsMarkedInvalid(@TempDir Path dir) {
        ScheduledTask never = recordWith("0 0 12 31 2 ? *", TaskStatus.ACTIVE);
        new MarkdownScheduledTaskStore(dir).save(never);
        DynamicTaskScheduler restarted = schedulerOver(new MarkdownScheduledTaskStore(dir));
        try {
            TaskRestoreReport report = restarted.restore();

            assertEquals(1, report.invalid());
            assertNull(scheduler.getScheduledJob(never.id()));
        } finally {
            restarted.cancel(never.id());
        }
    }

    @Test
    void aTemplateBackedTaskSurvivesStoreAndRestoreAtBoot(@TempDir Path dir) {
        MarkdownScheduledTaskStore disk = new MarkdownScheduledTaskStore(dir);
        ScheduledTask templateTask = new ScheduledTask(DynamicTaskScheduler.ID_PREFIX + UUID.randomUUID(),
                MEMORY, TELEGRAM, null, RECURRING, false,
                ZonedDateTime.now(ZoneId.of("UTC")).toInstant(), TaskStatus.ACTIVE,
                "daily-audit", Map.of("repo", "acme/app"));
        disk.save(templateTask);
        DynamicTaskScheduler restarted = schedulerOver(new MarkdownScheduledTaskStore(dir));
        try {
            TaskRestoreReport report = restarted.restore();

            assertEquals(1, report.restored());
            TaskView view = restarted.list().get(0);
            assertEquals("daily-audit", view.task().crewTemplate());
            assertEquals(Map.of("repo", "acme/app"), view.task().crewValues());
            assertEquals("crew: daily-audit", view.task().displayLabel());
        } finally {
            restarted.cancel(templateTask.id());
        }
    }

    @Test
    void aOneShotCutByARestartIsListedToldOnceAndNeverRunAgain(@TempDir Path dir) {
        ScheduledTask cut = oneShotCutWhileRunning(TELEGRAM);
        new MarkdownScheduledTaskStore(dir).save(cut);
        DynamicTaskScheduler restarted = schedulerOver(new MarkdownScheduledTaskStore(dir));

        assertEquals(1, restarted.restore().missed());

        TaskView view = restarted.list().getFirst();
        assertEquals(TaskStatus.MISSED, view.task().status());
        assertTrue(view.task().interrupted());
        assertNull(view.nextFire());
        ArgumentCaptor<ScheduledTaskFailedEvent> told = ArgumentCaptor.forClass(ScheduledTaskFailedEvent.class);
        verify(failures).fireAsync(told.capture());
        assertEquals(cut.id(), told.getValue().taskId());
        assertEquals(TELEGRAM, told.getValue().destination());
        assertTrue(told.getValue().interrupted());

        restarted.fire(cut.id());
        schedulerOver(new MarkdownScheduledTaskStore(dir)).restore();

        verifyNoInteractions(runner);
        verify(failures, times(1)).fireAsync(any());
    }

    @Test
    void aCutOneShotThatRepliesInItsConversationIsListedWithoutAMessage(@TempDir Path dir) {
        new MarkdownScheduledTaskStore(dir).save(oneShotCutWhileRunning(TaskDestination.CONVERSATION));
        DynamicTaskScheduler restarted = schedulerOver(new MarkdownScheduledTaskStore(dir));

        restarted.restore();

        assertTrue(restarted.list().getFirst().task().interrupted());
        verifyNoInteractions(failures);
    }

    @Test
    void aOneShotThatBreaksBecauseTheAgentStopsIsToldByTheNextStart(@TempDir Path dir) {
        DynamicTaskScheduler stopping = schedulerOver(new MarkdownScheduledTaskStore(dir));
        String id = stopping.create(MEMORY, TELEGRAM, "pay the bill", ONE_SHOT).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenAnswer(invocation -> {
            stopping.onStop(new ShutdownEvent());
            throw new IllegalStateException("the model client is closed");
        });

        stopping.fire(id);

        assertTrue(recordOf(id, dir).running());
        verifyNoInteractions(failures);

        DynamicTaskScheduler restarted = schedulerOver(new MarkdownScheduledTaskStore(dir));
        restarted.restore();

        assertTrue(recordOf(id, dir).interrupted());
        verify(failures, times(1)).fireAsync(any());
    }

    @Test
    void aOneShotWhoseRecordCannotBeRemovedIsNotRunAgain(@TempDir Path dir) {
        MarkdownScheduledTaskStore disk = spy(new MarkdownScheduledTaskStore(dir));
        doThrow(new IllegalStateException("read only")).when(disk).delete(anyString());
        DynamicTaskScheduler tasksOnDisk = schedulerOver(disk);
        String id = tasksOnDisk.create(MEMORY, TELEGRAM, "pay the bill", ONE_SHOT).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenReturn("paid");

        tasksOnDisk.fire(id);
        DynamicTaskScheduler restarted = schedulerOver(new MarkdownScheduledTaskStore(dir));
        restarted.restore();
        restarted.fire(id);

        assertNull(scheduler.getScheduledJob(id));
        verify(runner, times(1)).chat(eq(MEMORY), anyString());
    }

    @Test
    void aOneShotCancelledDuringItsRunLeavesNoRecord(@TempDir Path dir) {
        DynamicTaskScheduler running = schedulerOver(new MarkdownScheduledTaskStore(dir));
        String id = running.create(MEMORY, TELEGRAM, "pay the bill", ONE_SHOT).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenAnswer(invocation -> {
            assertTrue(running.cancel(id));
            return "paid";
        });

        running.fire(id);

        assertFalse(hasRecord(id, dir));
        assertTrue(running.list().isEmpty());
    }

    /** What is on disk when the process dies in the middle of the run. */
    private ScheduledTask oneShotCutWhileRunning(TaskDestination destination) {
        String id = tasks.create(MEMORY, destination, "pay the bill", ONE_SHOT).task().id();
        AtomicReference<ScheduledTask> atTheCut = new AtomicReference<>();
        when(runner.chat(eq(MEMORY), anyString())).thenAnswer(invocation -> {
            atTheCut.set(recordOf(id));
            return "paid";
        });
        tasks.fire(id);
        clearInvocations(runner);
        return atTheCut.get();
    }

    private DynamicTaskScheduler schedulerOver(ScheduledTaskStore backing) {
        return new DynamicTaskScheduler(scheduler, runner, mock(ConversationLifecycle.class), delivery, events,
                failures,
                config, backing, mock(TaskAudit.class), ActivityLog.NOOP);
    }

    private ScheduledTask recordOf(String id) {
        return recordOf(id, null);
    }

    private ScheduledTask recordOf(String id, Path dir) {
        ScheduledTaskStore source = dir == null ? store : new MarkdownScheduledTaskStore(dir);
        return source.loadAll().stream()
                .filter(record -> record.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no stored record for " + id));
    }

    private boolean hasRecord(String id) {
        return hasRecord(id, null);
    }

    private boolean hasRecord(String id, Path dir) {
        ScheduledTaskStore source = dir == null ? store : new MarkdownScheduledTaskStore(dir);
        return source.loadAll().stream().anyMatch(record -> record.id().equals(id));
    }

    private static ScheduledTask recordWith(String cron, TaskStatus status) {
        return new ScheduledTask(DynamicTaskScheduler.ID_PREFIX + UUID.randomUUID(), MEMORY, TELEGRAM, "stretch",
                cron, DynamicTaskScheduler.isOneShot(cron), ZonedDateTime.now(ZoneId.of("UTC")).toInstant(), status);
    }
}
