package dev.omatheusmesmo.qlawkus.task;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityQuery;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyPause;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.task.TaskAuditEvent.Stage;
import dev.omatheusmesmo.qlawkus.usage.SpendLimitReachedException;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.specification.RequestSpecification;

@QuarkusTest
class DynamicTaskSchedulerRunNowTest {

    private static final String MEMORY = "telegram:42";
    private static final TaskDestination TELEGRAM = new TaskDestination("telegram", "42", "topic-7");
    private static final String RECURRING = "0 0 9 * * ? 2099";
    private static final String ONE_SHOT = "0 0 12 15 6 ? 2099";

    @Inject
    DynamicTaskScheduler tasks;

    @Inject
    ScheduledTaskStore store;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    ActivityLog activityLog;

    @Inject
    AutonomyPause autonomyPause;

    @InjectMock
    AgentRunner runner;

    @InjectMock
    ConversationLifecycle lifecycle;

    @BeforeEach
    void resetState() {
        delivery.clear();
        autonomyPause.resume();
        RunNowProbe.AUDIT.clear();
        RunNowProbe.RESULTS.clear();
        RunNowProbe.FAILURES.clear();
    }

    @AfterEach
    void cleanup() {
        delivery.clear();
        autonomyPause.resume();
        tasks.list().forEach(view -> tasks.cancel(view.task().id()));
    }

    @Test
    void runNowRunsThroughRealPathWithoutMovingScheduleOrRetiringOneShot() {
        TaskView created = tasks.create(MEMORY, TELEGRAM, "Check deployments", ONE_SHOT);
        String id = created.task().id();
        Instant beforeNextFire = created.nextFire();
        AtomicReference<Seen> seen = new AtomicReference<>();
        when(runner.chat(eq(MEMORY), anyString())).thenAnswer(invocation -> {
            seen.set(new Seen(
                    delivery.memoryId(),
                    delivery.providerId(),
                    delivery.chatId(),
                    delivery.threadId(),
                    delivery.unattended(),
                    WorkloadContext.current(),
                    invocation.getArgument(1)));
            return "All green.";
        });

        owner().post("/api/admin/scheduled-tasks/" + id + "/run")
                .then()
                .statusCode(200)
                .body("taskId", equalTo(id))
                .body("outcome", equalTo("QUEUED"));

        Seen actual = seen.get();
        assertNotNull(actual);
        assertEquals(MEMORY, actual.memoryId());
        assertEquals("telegram", actual.providerId());
        assertEquals("42", actual.chatId());
        assertEquals("topic-7", actual.threadId());
        assertTrue(actual.unattended());
        assertEquals(WorkloadContext.INTERACTIVE, actual.workload());
        assertTrue(actual.prompt().contains("What the owner asked for: Check deployments"));

        TaskView after = find(id);
        assertEquals(beforeNextFire, after.nextFire());
        assertEquals(TaskStatus.ACTIVE, after.task().status());
        assertEquals(0, after.task().runs().started());

        Awaitility.await().atMost(Duration.ofSeconds(5))
                .until(() -> !RunNowProbe.RESULTS.isEmpty());
        WorkflowResultReadyEvent delivered = RunNowProbe.RESULTS.getFirst();
        assertEquals("telegram", delivered.providerId());
        assertEquals("42", delivered.chatId());
        assertEquals("topic-7", delivered.threadId());
        assertEquals("All green.", delivered.response());

        List<TaskAuditEvent> auditEvents = auditFor(id);
        assertEquals(List.of(Stage.STARTED, Stage.QUEUED),
                auditEvents.stream().map(TaskAuditEvent::stage).toList());
        assertTrue(auditEvents.stream().allMatch(TaskAuditEvent::manual));

        ActivityEntry entry = latestActivityFor(id);
        assertEquals("manual-queued", entry.outcome());
        assertEquals("telegram", entry.destination());
        assertEquals(MEMORY, entry.conversationId());
    }

    @Test
    void scheduledFiringAuditAndActivityAreNotMarkedManual() {
        String id = tasks.create(MEMORY, TELEGRAM, "Regular run", RECURRING).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenReturn("Scheduled ok.");

        tasks.fire(id);

        Awaitility.await().atMost(Duration.ofSeconds(5))
                .until(() -> !RunNowProbe.RESULTS.isEmpty());
        List<TaskAuditEvent> auditEvents = auditFor(id);
        assertEquals(List.of(Stage.STARTED, Stage.QUEUED),
                auditEvents.stream().map(TaskAuditEvent::stage).toList());
        assertTrue(auditEvents.stream().noneMatch(TaskAuditEvent::manual));
        assertEquals("queued", latestActivityFor(id).outcome());
    }

    @Test
    void runNowRequiresAuthenticationAndRefusesUnknownMissedInvalid() {
        String unknown = DynamicTaskScheduler.ID_PREFIX + "does-not-exist";
        ScheduledTask missed = new ScheduledTask(DynamicTaskScheduler.ID_PREFIX + "missed-runnow", MEMORY, TELEGRAM,
                "Missed task", "0 0 12 15 6 ? 2020", true, Instant.now(), TaskStatus.ACTIVE);
        ScheduledTask invalid = new ScheduledTask(DynamicTaskScheduler.ID_PREFIX + "invalid-runnow", MEMORY, TELEGRAM,
                "Invalid task", "not a cron", false, Instant.now(), TaskStatus.ACTIVE);
        store.save(missed);
        store.save(invalid);
        tasks.restore();

        given().when().post("/api/admin/scheduled-tasks/" + unknown + "/run")
                .then().statusCode(401);
        owner().post("/api/admin/scheduled-tasks/" + unknown + "/run")
                .then().statusCode(404).body("error", containsString("No agent-scheduled task"));
        owner().post("/api/admin/scheduled-tasks/" + missed.id() + "/run")
                .then().statusCode(409).body("error", containsString("missed"));
        owner().post("/api/admin/scheduled-tasks/" + invalid.id() + "/run")
                .then().statusCode(409).body("error", containsString("invalid"));

        verifyNoInteractions(runner);
    }

    @Test
    void runNowRefusesWhenTaskIsAlreadyRunning() throws Exception {
        String id = tasks.create(MEMORY, TELEGRAM, "Slow task", RECURRING).task().id();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(runner.chat(eq(MEMORY), anyString())).thenAnswer(invocation -> {
            entered.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return "Finished slow task.";
        });

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> tasks.runNow(id));
            assertTrue(entered.await(5, TimeUnit.SECONDS));

            owner().post("/api/admin/scheduled-tasks/" + id + "/run")
                    .then()
                    .statusCode(409)
                    .body("error", containsString("already running"));

            release.countDown();
            assertEquals(TaskRunResult.Outcome.QUEUED, first.get(5, TimeUnit.SECONDS).outcome());
        }

        verify(runner).chat(eq(MEMORY), anyString());
        Awaitility.await().atMost(Duration.ofSeconds(5))
                .until(() -> !RunNowProbe.RESULTS.isEmpty());
    }

    @Test
    void oneTimeTaskDueDuringARunNowStillRuns() throws Exception {
        String id = tasks.create(MEMORY, TELEGRAM, "Only once", ONE_SHOT).task().id();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(runner.chat(eq(MEMORY), anyString())).thenAnswer(invocation -> {
            entered.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return "Done.";
        });

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var manual = executor.submit(() -> tasks.runNow(id));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            var due = executor.submit(() -> tasks.fire(id));
            release.countDown();
            manual.get(5, TimeUnit.SECONDS);
            due.get(5, TimeUnit.SECONDS);
        }

        verify(runner, times(2)).chat(eq(MEMORY), anyString());
        assertTrue(tasks.list().stream().noneMatch(view -> view.task().id().equals(id)));
    }

    @Test
    void runNowWorksWhileAutonomyIsPaused() {
        String id = tasks.create(MEMORY, TELEGRAM, "Run while paused", ONE_SHOT).task().id();
        autonomyPause.pause();
        when(runner.chat(eq(MEMORY), anyString())).thenReturn("Ran anyway.");

        owner().post("/api/admin/scheduled-tasks/" + id + "/run")
                .then()
                .statusCode(200)
                .body("outcome", equalTo("QUEUED"));

        assertEquals(TaskStatus.ACTIVE, find(id).task().status());
        Awaitility.await().atMost(Duration.ofSeconds(5))
                .until(() -> !RunNowProbe.RESULTS.isEmpty());
    }

    @Test
    void runNowFailureDoesNotPauseOrChangeFailureCount() {
        String id = tasks.create(MEMORY, TELEGRAM, "Flaky task", RECURRING).task().id();
        when(runner.chat(eq(MEMORY), anyString())).thenThrow(new IllegalStateException("boom"));

        for (int i = 0; i < 5; i++) {
            owner().post("/api/admin/scheduled-tasks/" + id + "/run")
                    .then()
                    .statusCode(500)
                    .body("error", containsString("IllegalStateException"));
        }

        ScheduledTask after = find(id).task();
        assertEquals(TaskStatus.ACTIVE, after.status());
        assertEquals(0, after.runs().failures());
        assertEquals(0, after.runs().started());

        List<TaskAuditEvent> auditEvents = auditFor(id);
        assertTrue(auditEvents.stream().anyMatch(e -> e.stage() == Stage.EXECUTION_FAILED && e.manual()));
        assertFalse(auditEvents.stream().anyMatch(e -> e.stage() == Stage.PAUSED));
        assertEquals("manual-failed", latestActivityFor(id).outcome());
        Awaitility.await().atMost(Duration.ofSeconds(5))
                .until(() -> RunNowProbe.FAILURES.size() == 5);
        assertTrue(RunNowProbe.FAILURES.stream().allMatch(failure -> failure.pausedAfter() == 0));
    }

    @Test
    void runNowRunsPausedTaskWithoutChangingItsStatusOrFailures() {
        ScheduledTask paused = new ScheduledTask(DynamicTaskScheduler.ID_PREFIX + "paused-runnow", MEMORY, TELEGRAM,
                "Paused check", RECURRING, false, Instant.now(), TaskStatus.PAUSED, null, null,
                new TaskRuns(null, 0, 3));
        store.save(paused);
        tasks.restore();
        when(runner.chat(eq(MEMORY), anyString())).thenReturn("Works now.");

        owner().post("/api/admin/scheduled-tasks/" + paused.id() + "/run")
                .then()
                .statusCode(200)
                .body("outcome", equalTo("QUEUED"));

        ScheduledTask after = find(paused.id()).task();
        assertEquals(TaskStatus.PAUSED, after.status());
        assertEquals(3, after.runs().failures());
        Awaitility.await().atMost(Duration.ofSeconds(5))
                .until(() -> !RunNowProbe.RESULTS.isEmpty());
    }

    @Test
    void runNowShowsSpendingLimitPlainlyWithoutRetiringOrFailing() {
        String id = tasks.create(MEMORY, TELEGRAM, "Costly check", ONE_SHOT).task().id();
        when(runner.chat(eq(MEMORY), anyString()))
                .thenThrow(new SpendLimitReachedException("Daily spending limit reached; resets tomorrow."));

        owner().post("/api/admin/scheduled-tasks/" + id + "/run")
                .then()
                .statusCode(429)
                .body("error", equalTo("Daily spending limit reached; resets tomorrow."));

        ScheduledTask after = find(id).task();
        assertEquals(TaskStatus.ACTIVE, after.status());
        assertEquals("manual-skipped", latestActivityFor(id).outcome());
        assertTrue(RunNowProbe.FAILURES.isEmpty());
    }

    @Test
    void runNowReportsKeptAndNoReplyOutcomes() {
        String keptId = tasks.create("console", TaskDestination.CONVERSATION, "Local note", RECURRING).task().id();
        String blankId = tasks.create(MEMORY, TELEGRAM, "Silent check", RECURRING).task().id();
        when(runner.chat(eq("console"), anyString())).thenReturn("Kept here.");
        when(runner.chat(eq(MEMORY), anyString())).thenReturn("   ");

        owner().post("/api/admin/scheduled-tasks/" + keptId + "/run")
                .then().statusCode(200).body("outcome", equalTo("KEPT"));
        owner().post("/api/admin/scheduled-tasks/" + blankId + "/run")
                .then().statusCode(200).body("outcome", equalTo("NO_REPLY"));

        assertTrue(auditFor(keptId).stream().anyMatch(e -> e.stage() == Stage.KEPT && e.manual()));
        assertTrue(auditFor(blankId).stream().anyMatch(e -> e.stage() == Stage.NO_REPLY && e.manual()));
        assertEquals("manual-kept", latestActivityFor(keptId).outcome());
        assertEquals("manual-no-reply", latestActivityFor(blankId).outcome());
        assertTrue(RunNowProbe.RESULTS.isEmpty());
    }

    private TaskView find(String id) {
        return tasks.list().stream()
                .filter(view -> view.task().id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private List<TaskAuditEvent> auditFor(String id) {
        return RunNowProbe.AUDIT.stream()
                .filter(event -> id.equals(event.taskId()) && event.stage() != Stage.SCHEDULED)
                .toList();
    }

    private ActivityEntry latestActivityFor(String id) {
        return activityLog.recent(new ActivityQuery(ActivityKind.SCHEDULED_TASK, null, 50)).stream()
                .filter(entry -> id.equals(entry.name()))
                .findFirst()
                .orElseThrow();
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test");
    }

    record Seen(String memoryId, String providerId, String chatId, String threadId, boolean unattended,
            String workload, String prompt) {
    }

    @ApplicationScoped
    static class RunNowProbe {

        static final List<TaskAuditEvent> AUDIT = new CopyOnWriteArrayList<>();
        static final List<WorkflowResultReadyEvent> RESULTS = new CopyOnWriteArrayList<>();
        static final List<ScheduledTaskFailedEvent> FAILURES = new CopyOnWriteArrayList<>();

        void onAudit(@Observes TaskAuditEvent event) {
            AUDIT.add(event);
        }

        void onResult(@ObservesAsync WorkflowResultReadyEvent event) {
            RESULTS.add(event);
        }

        void onFailure(@ObservesAsync ScheduledTaskFailedEvent event) {
            FAILURES.add(event);
        }
    }
}
