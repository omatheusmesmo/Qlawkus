package dev.omatheusmesmo.qlawkus.task;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.LogRecord;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.logging.CapturedLogs;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownScheduledTaskStore;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Pins the agent-created task registry against the real Quarkus scheduler. Crons are far in the future
 * so the scheduler never fires them on its own; every run is triggered directly through
 * {@link DynamicTaskScheduler#fire(String)}.
 */
@QuarkusTest
class DynamicTaskSchedulerTest {

    private static final String MEMORY = "telegram:42";
    private static final TaskDestination TELEGRAM = new TaskDestination("telegram", "42");
    private static final String RECURRING = "0 0 9 * * ? 2099";
    private static final String ONE_SHOT = "0 0 12 15 6 ? 2099";

    @Inject
    DynamicTaskScheduler tasks;

    @Inject
    Scheduler scheduler;

    @Inject
    AgentConfig config;

    @Inject
    AgentDeliveryContext delivery;

    @InjectMock
    AgentRunner runner;

    @InjectMock
    ConversationLifecycle lifecycle;

    @BeforeEach
    void clearDeliveryAndProbe() {
        delivery.clear();
        ResultProbe.RESULTS.clear();
        ResultProbe.FAILURES.clear();
    }

    @AfterEach
    void cancelEverythingItCreated() {
        delivery.clear();
        tasks.list().forEach(view -> tasks.cancel(view.task().id()));
    }

    @Test
    void aRecurringTaskGetsANamespacedIdAndFiresInTheConfiguredZone() {
        TaskView view = tasks.create(MEMORY, TELEGRAM, "stand up", RECURRING);

        assertTrue(view.task().id().startsWith(DynamicTaskScheduler.ID_PREFIX), view.task().id());
        assertFalse(view.task().oneShot());
        ZonedDateTime local = view.nextFire().atZone(ZoneId.of(config.timezone()));
        assertEquals(LocalTime.of(9, 0), local.toLocalTime(), "the cron is read in qlawkus.agent.timezone");
        assertNotNull(scheduler.getScheduledJob(view.task().id()), "the job is registered with the scheduler");
    }

    @Test
    void anExactDateCronIsRecognisedAsOneShot() {
        assertTrue(DynamicTaskScheduler.isOneShot(ONE_SHOT));
        assertFalse(DynamicTaskScheduler.isOneShot(RECURRING));
        assertFalse(DynamicTaskScheduler.isOneShot("0 0 9 * * ?"));
        assertFalse(DynamicTaskScheduler.isOneShot("0 0 9 15 6 ? *"), "a wildcard year is not a single date");
        assertFalse(DynamicTaskScheduler.isOneShot("0 */5 9 15 6 ? 2099"), "a step makes it fire more than once");
    }

    @Test
    void aOneShotTaskIsUnscheduledBeforeTheModelRuns() {
        String id = tasks.create(MEMORY, TELEGRAM, "pay the bill", ONE_SHOT).task().id();
        AtomicReference<Boolean> stillScheduledDuringRun = new AtomicReference<>();
        when(runner.chat(eq(MEMORY), anyString())).thenAnswer(invocation -> {
            stillScheduledDuringRun.set(scheduler.getScheduledJob(id) != null);
            return "paid";
        });

        tasks.fire(id);

        assertFalse(Boolean.TRUE.equals(stillScheduledDuringRun.get()), "the job is already gone when the model is called");
        assertNull(scheduler.getScheduledJob(id));
        assertTrue(tasks.list().stream().noneMatch(view -> view.task().id().equals(id)));
        awaitDelivery("paid");
    }

    @Test
    void concurrentFiringsCanClaimAOneShotDiscordReminderOnlyOnce() throws Exception {
        var destination = new TaskDestination("discord", "confirmed-chat");
        String id = tasks.create("console", destination, "test reminder", tasks.cronInMinutes(5)).task().id();
        when(runner.chat(eq("console"), anyString())).thenReturn("Reminder");

        try (var dispatchers = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = dispatchers.submit(() -> tasks.fire(id));
            var second = dispatchers.submit(() -> tasks.fire(id));
            first.get();
            second.get();
        }

        Mockito.verify(runner).chat(eq("console"), Mockito.contains("What the owner asked for: test reminder"));
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !ResultProbe.RESULTS.isEmpty());
        assertEquals(List.of(new Delivered("discord", "confirmed-chat", "Reminder")), ResultProbe.RESULTS);
    }

    @Test
    void aOneShotTaskIsRemovedEvenWhenItsRunFails() {
        String id = tasks.create(MEMORY, TELEGRAM, "pay the bill", ONE_SHOT).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenThrow(new IllegalStateException("model unavailable"));

        assertDoesNotThrow(() -> tasks.fire(id), "a failed run is reported through the asynchronous notice");

        Awaitility.await().atMost(Duration.ofSeconds(5))
                .until(() -> ResultProbe.FAILURES.stream().anyMatch(event -> id.equals(event.taskId())));
        var failure = ResultProbe.FAILURES.stream().filter(event -> id.equals(event.taskId())).findFirst().orElseThrow();
        assertEquals(id, failure.taskId());
        assertEquals(TELEGRAM, failure.destination());
        assertNotNull(failure.runId());
        Mockito.verify(runner, Mockito.times(1)).chat(eq(MEMORY), anyString());
        assertNull(scheduler.getScheduledJob(id));
        assertTrue(tasks.list().stream().noneMatch(view -> view.task().id().equals(id)));
    }

    @Test
    void aOneShotFiredByTheRealSchedulerRunsOnceAndRemovesItself() {
        ZonedDateTime soon = ZonedDateTime.now(ZoneId.of(config.timezone())).plusSeconds(3).truncatedTo(ChronoUnit.SECONDS);
        String cron = String.format("%d %d %d %d %d ? %d", soon.getSecond(), soon.getMinute(), soon.getHour(),
                soon.getDayOfMonth(), soon.getMonthValue(), soon.getYear());
        String id = tasks.create(MEMORY, TELEGRAM, "ring the bell", cron).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenReturn("ding");

        Awaitility.await().atMost(Duration.ofSeconds(20)).until(() -> !ResultProbe.RESULTS.isEmpty());

        Mockito.verify(runner, Mockito.times(1)).chat(eq(MEMORY), anyString());
        assertEquals(List.of(new Delivered("telegram", "42", "ding")), ResultProbe.RESULTS);
        assertNull(scheduler.getScheduledJob(id), "the scheduler dropped the one-shot after its run");
    }

    @Test
    void aRecurringTaskRemainsScheduledAfterItsRun() {
        String id = tasks.create(MEMORY, TELEGRAM, "stand up", RECURRING).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenReturn("standing up");

        tasks.fire(id);

        assertNotNull(scheduler.getScheduledJob(id));
        assertTrue(tasks.list().stream().anyMatch(view -> view.task().id().equals(id)));
        awaitDelivery("standing up");
    }

    @Test
    void aRunUsesTheOriginConversationAndDeliversToTheDestinationOnTheInteractiveWorkload() {
        String id = tasks.create(MEMORY, TELEGRAM, "stretch", RECURRING).task().id();
        AtomicReference<Seen> seen = new AtomicReference<>();
        when(runner.chat(eq(MEMORY), anyString())).thenAnswer(invocation -> {
            seen.set(new Seen(delivery.memoryId(), delivery.providerId(), delivery.chatId(),
                    WorkloadContext.current(), invocation.getArgument(1), delivery.unattended()));
            return "time to stretch";
        });

        tasks.fire(id);

        Seen observed = seen.get();
        assertEquals(MEMORY, observed.memoryId(), "the run keeps the conversation that scheduled it");
        assertEquals("telegram", observed.providerId(), "the run delivers to the destination");
        assertEquals("42", observed.chatId());
        assertTrue(observed.unattended(), "a scheduled task run is marked unattended");
        assertEquals(WorkloadContext.INTERACTIVE, observed.workload(), "an owner request is never batch work");
        assertTrue(observed.prompt().contains("stretch"), "the agent receives the owner's request");
        assertNull(delivery.memoryId(), "the delivery context is cleared after the run");
        assertFalse(delivery.unattended(), "unattended is cleared after the run");
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !ResultProbe.RESULTS.isEmpty());
        assertEquals(List.of(new Delivered("telegram", "42", "time to stretch")), ResultProbe.RESULTS);
    }

    @Test
    void aTaskScheduledFromAThreadFiresIntoThatThread() {
        String id = tasks.create(MEMORY, new TaskDestination("discord", "42", "777"), "stretch", RECURRING).task().id();
        AtomicReference<String> threadDuringTurn = new AtomicReference<>();
        when(runner.chat(eq(MEMORY), anyString())).thenAnswer(invocation -> {
            threadDuringTurn.set(delivery.threadId());
            return "time to stretch";
        });

        tasks.fire(id);

        assertEquals("777", threadDuringTurn.get(), "the run keeps the thread it was scheduled from");
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !ResultProbe.RESULTS.isEmpty());
        assertEquals(List.of(new Delivered("discord", "42", "777", "time to stretch")), ResultProbe.RESULTS);
    }

    @Test
    void aTaskOfAConversationWithNoChatRunsThereAndSendsNothing() {
        String local = tasks.create(MEMORY, TaskDestination.CONVERSATION, "write the file", RECURRING).task().id();
        String failing = tasks.create(MEMORY, TaskDestination.CONVERSATION, "fail", RECURRING).task().id();
        String sent = tasks.create(MEMORY, TELEGRAM, "stretch", RECURRING).task().id();
        List<Seen> seen = new CopyOnWriteArrayList<>();
        when(runner.chat(eq(MEMORY), anyString())).thenAnswer(invocation -> {
            String prompt = invocation.getArgument(1);
            seen.add(new Seen(delivery.memoryId(), delivery.providerId(), delivery.chatId(),
                    WorkloadContext.current(), prompt, delivery.unattended()));
            if (prompt.contains("fail")) {
                throw new IllegalStateException("model down");
            }
            return prompt.contains("write the file") ? "written" : "time to stretch";
        });

        tasks.fire(local);
        tasks.fire(failing);
        tasks.fire(sent);

        assertEquals("rest", seen.getFirst().providerId(), "the turn looks like any other of the console");
        assertNull(seen.getFirst().chatId());
        assertTrue(seen.getFirst().unattended());
        awaitDelivery("time to stretch");
        assertEquals(List.of(new Delivered("telegram", "42", "time to stretch")), ResultProbe.RESULTS);
        assertEquals(List.of(), ResultProbe.FAILURES);
    }

    @Test
    void aRunAppliesTheBackgroundIdleRuleToItsConversationBeforeTheTurn() {
        String id = tasks.create(MEMORY, TELEGRAM, "water the plants", RECURRING).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenReturn("done");

        tasks.fire(id);

        InOrder order = Mockito.inOrder(lifecycle, runner);
        order.verify(lifecycle).beforeBackgroundTurn(MEMORY);
        order.verify(runner).chat(eq(MEMORY), anyString());
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !ResultProbe.RESULTS.isEmpty());
    }

    @Test
    void aBlankResponseDeliversNothing() {
        String blank = tasks.create(MEMORY, TELEGRAM, "quiet", RECURRING).task().id();
        String answered = tasks.create(MEMORY, TELEGRAM, "loud", RECURRING).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenAnswer(invocation -> {
            String prompt = invocation.getArgument(1);
            return prompt.contains("quiet") ? "   " : "hello";
        });

        tasks.fire(blank);
        tasks.fire(answered);

        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !ResultProbe.RESULTS.isEmpty());
        assertEquals(List.of(new Delivered("telegram", "42", "hello")), ResultProbe.RESULTS);
    }

    @Test
    void aScheduledTaskLogsItsDestinationCronAndNextRunButNotItsText() {
        try (CapturedLogs logs = new CapturedLogs()) {
            TaskView view = tasks.create(MEMORY, TELEGRAM, "bake the cake", RECURRING);

            String line = logs.info().stream().map(LogRecord::getMessage)
                    .filter(m -> m.startsWith("Scheduled agent task " + view.task().id()))
                    .findFirst().orElseThrow();
            assertTrue(line.contains("provider=telegram"), line);
            assertFalse(line.contains("chatId="), line);
            assertTrue(line.contains("cron=" + RECURRING), line);
            assertTrue(line.contains("nextFire=" + view.nextFire()), line);
            assertFalse(line.contains("bake the cake"), line);
        }
    }

    @Test
    void aFiredTaskLogsItsStartAndQueuedOutcomeButNotItsText() {
        String id = tasks.create(MEMORY, TELEGRAM, "bake the cake", RECURRING).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenReturn("cake is ready");

        try (CapturedLogs logs = new CapturedLogs()) {
            tasks.fire(id);

            List<String> lines = logs.info().stream().map(LogRecord::getMessage)
                    .filter(m -> m.contains(id)).toList();
            assertTrue(lines.stream().anyMatch(m -> m.equals("Job " + id + " started")), lines.toString());
            assertTrue(lines.stream().anyMatch(m -> m.startsWith("Job " + id + " finished")
                    && m.contains("destination=telegram") && m.contains("outcome=queued")), lines.toString());
            assertTrue(lines.stream().noneMatch(m -> m.contains("bake the cake")), lines.toString());
        }
        awaitDelivery("cake is ready");
    }

    @Test
    void aFiredTaskWithNoReplyLogsThatItDeliveredNothing() {
        String id = tasks.create(MEMORY, TELEGRAM, "stay quiet", RECURRING).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenReturn("  ");

        try (CapturedLogs logs = new CapturedLogs()) {
            tasks.fire(id);

            assertTrue(logs.info().stream().map(LogRecord::getMessage)
                    .anyMatch(m -> m.startsWith("Job " + id + " finished") && m.contains("outcome=no-reply")));
        }
    }

    @Test
    void aFailedFiredTaskLogsItsOutcomeByExceptionClassOnly() {
        String id = tasks.create(MEMORY, TELEGRAM, "pay the bill", RECURRING).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenThrow(new IllegalStateException("model unavailable at 10.0.0.7"));

        try (CapturedLogs logs = new CapturedLogs()) {
            tasks.fire(id);

            String failure = logs.warnings().stream().map(LogRecord::getMessage)
                    .filter(m -> m.startsWith("Job " + id + " failed"))
                    .findFirst().orElseThrow();
            assertTrue(failure.contains("error=IllegalStateException"), failure);
            assertFalse(failure.contains("10.0.0.7"), failure);
        }
    }

    @Test
    void aFiredTaskThatWasAlreadyCancelledDoesNothing() {
        String id = tasks.create(MEMORY, TELEGRAM, "stretch", RECURRING).task().id();
        assertTrue(tasks.cancel(id));

        assertDoesNotThrow(() -> tasks.fire(id));
    }

    @Test
    void aBlankOrOverlongTaskIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> tasks.create(MEMORY, TELEGRAM, "   ", RECURRING));
        String overlong = "x".repeat(DynamicTaskScheduler.MAX_TASK_LENGTH + 1);
        assertThrows(IllegalArgumentException.class, () -> tasks.create(MEMORY, TELEGRAM, overlong, RECURRING));
        assertEquals(0, tasks.list().size());
    }

    @Test
    void anInvalidCronIsRejectedAndNothingIsLeftScheduled() {
        assertThrows(IllegalArgumentException.class,
                () -> tasks.create(MEMORY, TELEGRAM, "stretch", "every tuesday at lunch"));
        assertEquals(0, tasks.list().size());
    }

    @Test
    void aCronThatNeverFiresAgainIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> tasks.create(MEMORY, TELEGRAM, "too late", "0 0 12 15 6 ? 2001"));
        assertEquals(0, tasks.list().size());
    }

    @Test
    void theNumberOfAgentTasksIsCapped() {
        for (int i = 0; i < DynamicTaskScheduler.MAX_TASKS; i++) {
            tasks.create(MEMORY, TELEGRAM, "task " + i, RECURRING);
        }

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> tasks.create(MEMORY, TELEGRAM, "one too many", RECURRING));

        assertTrue(refused.getMessage().contains(String.valueOf(DynamicTaskScheduler.MAX_TASKS)), refused.getMessage());
        assertEquals(DynamicTaskScheduler.MAX_TASKS, tasks.list().size());
    }

    @Test
    void aOneTimeCronForADelayIsAnExactDateInTheConfiguredZone() {
        String cron = tasks.cronInMinutes(120);

        assertTrue(DynamicTaskScheduler.isOneShot(cron), cron);
        TaskView view = tasks.create(MEMORY, TELEGRAM, "stretch", cron);
        long minutesAway = Duration.between(Instant.now(), view.nextFire()).toMinutes();
        assertTrue(minutesAway >= 118 && minutesAway <= 120, "fires about two hours from now: " + minutesAway);
    }

    @Test
    void cancelRemovesAnAgentTaskFromTheSchedulerAndTheList() {
        String id = tasks.create(MEMORY, TELEGRAM, "stretch", RECURRING).task().id();

        assertTrue(tasks.cancel(id));

        assertNull(scheduler.getScheduledJob(id));
        assertEquals(0, tasks.list().size());
    }

    @Test
    void cancelRefusesAnyIdTheAgentDidNotCreate() {
        String staticJob = scheduler.getScheduledJobs().stream()
                .map(trigger -> trigger.getId())
                .filter(id -> !id.startsWith(DynamicTaskScheduler.ID_PREFIX))
                .findFirst()
                .orElseThrow(() -> new AssertionError("the app's own @Scheduled jobs are expected to be registered"));

        assertFalse(tasks.cancel(staticJob), "a static job is never cancelled through the agent's registry");
        assertNotNull(scheduler.getScheduledJob(staticJob));
        assertFalse(tasks.cancel(DynamicTaskScheduler.ID_PREFIX + UUID.randomUUID()), "an unknown id");
        assertFalse(tasks.cancel(null));
        assertFalse(tasks.cancel(""));
    }

    @Test
    void aDestinationMustNameAProviderAndAChat() {
        assertThrows(IllegalArgumentException.class, () -> new TaskDestination(" ", "42"));
        assertThrows(IllegalArgumentException.class, () -> new TaskDestination("telegram", null));
        String longChat = "c".repeat(DynamicTaskScheduler.MAX_DESTINATION_LENGTH + 1);
        assertThrows(IllegalArgumentException.class, () -> new TaskDestination("telegram", longChat));
    }

    @Test
    void templateBackedTaskStartsCrewDirectlyWithoutCallingAgentRunnerAndSkipsOverlappingRuns() {
        AtomicInteger starts = new AtomicInteger();
        AtomicBoolean active = new AtomicBoolean(false);
        AtomicReference<Boolean> seenUnattended = new AtomicReference<>();
        ScheduledCrewStarter starter = new ScheduledCrewStarter() {
            @Override
            public void validate(String templateId, Map<String, String> values) {
            }

            @Override
            public String start(String templateId, Map<String, String> values, String memoryId,
                    TaskDestination destination) {
                seenUnattended.set(delivery.unattended());
                int n = starts.incrementAndGet();
                active.set(true);
                return "crew-" + n;
            }

            @Override
            public boolean isActive(String crewId) {
                return active.get();
            }
        };
        ConversationLifecycle crewLifecycle = Mockito.mock(ConversationLifecycle.class);
        DynamicTaskScheduler crewScheduler = new DynamicTaskScheduler(
                scheduler, runner, crewLifecycle, delivery, null, null, config,
                new MarkdownScheduledTaskStore(Path.of("target/test-crew-scheduler-" + UUID.randomUUID())),
                new TaskAudit(null), null, starter);

        String id = crewScheduler.createCrewTemplate(MEMORY, TELEGRAM, "daily-audit",
                Map.of("repo", "acme/app"), RECURRING).task().id();
        try {
            crewScheduler.fire(id);
            assertEquals(1, starts.get());
            assertEquals(Boolean.TRUE, seenUnattended.get());
            assertFalse(delivery.unattended());
            Mockito.verifyNoInteractions(runner, crewLifecycle);

            try (CapturedLogs logs = new CapturedLogs()) {
                crewScheduler.fire(id);
                assertEquals(1, starts.get());
                assertTrue(logs.info().stream().map(LogRecord::getMessage)
                        .anyMatch(msg -> msg.contains("Scheduled crew skipped")
                                && msg.contains("previous crew still active")));
            }

            active.set(false);
            crewScheduler.fire(id);
            assertEquals(2, starts.get());
            Mockito.verifyNoInteractions(runner);
        } finally {
            crewScheduler.cancel(id);
        }
    }

    @Test
    void templateBackedTaskSkipsWhenStoredCrewRemainsActiveAfterRestart() {
        AtomicInteger starts = new AtomicInteger();
        AtomicReference<String> storedActiveCrew = new AtomicReference<>("resumed-crew-1");
        AtomicReference<String> startedTaskId = new AtomicReference<>();
        ScheduledCrewStarter starter = new ScheduledCrewStarter() {
            @Override
            public void validate(String templateId, Map<String, String> values) {
            }

            @Override
            public String start(String templateId, Map<String, String> values, String memoryId,
                    TaskDestination destination) {
                throw new AssertionError("should pass taskId");
            }

            @Override
            public String start(String templateId, Map<String, String> values, String memoryId,
                    TaskDestination destination, String taskId) {
                startedTaskId.set(taskId);
                return "crew-" + starts.incrementAndGet();
            }

            @Override
            public boolean isActive(String crewId) {
                return crewId.equals(storedActiveCrew.get());
            }

            @Override
            public Optional<String> activeCrew(String taskId) {
                return Optional.ofNullable(storedActiveCrew.get());
            }
        };
        ConversationLifecycle crewLifecycle = Mockito.mock(ConversationLifecycle.class);
        DynamicTaskScheduler restarted = new DynamicTaskScheduler(
                scheduler, runner, crewLifecycle, delivery, null, null, config,
                new MarkdownScheduledTaskStore(Path.of("target/test-crew-restart-" + UUID.randomUUID())),
                new TaskAudit(null), null, starter);

        String id = restarted.createCrewTemplate(MEMORY, TELEGRAM, "daily-audit",
                Map.of("repo", "acme/app"), RECURRING).task().id();
        try {
            restarted.fire(id);
            assertEquals(0, starts.get());

            storedActiveCrew.set(null);
            restarted.fire(id);
            assertEquals(1, starts.get());
            assertEquals(id, startedTaskId.get());
        } finally {
            restarted.cancel(id);
        }
    }

    record Seen(String memoryId, String providerId, String chatId, String workload, String prompt,
            boolean unattended) {
    }

    record Delivered(String providerId, String chatId, String threadId, String response) {

        Delivered(String providerId, String chatId, String response) {
            this(providerId, chatId, null, response);
        }
    }

    @ApplicationScoped
    /**
     * Waits for the asynchronous delivery of a fired task's reply. A test that fires a task with a
     * non-blank reply must wait for it before ending, or the reply lands in the next test's probe.
     */
    private static void awaitDelivery(String response) {
        Awaitility.await().atMost(Duration.ofSeconds(5))
                .until(() -> ResultProbe.RESULTS.stream().anyMatch(delivered -> delivered.response().equals(response)));
    }

    static class ResultProbe {

        static final List<Delivered> RESULTS = new CopyOnWriteArrayList<>();
        static final List<ScheduledTaskFailedEvent> FAILURES = new CopyOnWriteArrayList<>();

        void on(@ObservesAsync WorkflowResultReadyEvent event) {
            RESULTS.add(new Delivered(event.providerId(), event.chatId(), event.threadId(), event.response()));
        }

        void onFailure(@ObservesAsync ScheduledTaskFailedEvent event) {
            FAILURES.add(event);
        }
    }
}
