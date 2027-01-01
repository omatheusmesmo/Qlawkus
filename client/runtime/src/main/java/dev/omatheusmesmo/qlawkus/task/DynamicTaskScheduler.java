package dev.omatheusmesmo.qlawkus.task;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityRecorder;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyGate;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomySource;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.JobLog;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.TasksConfig;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.task.TaskAuditEvent.Stage;
import dev.omatheusmesmo.qlawkus.usage.SpendLimitReachedException;
import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import io.quarkus.logging.Log;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.scheduler.Trigger;

/**
 * Tasks the agent schedules at the owner's request, kept apart from the application's own
 * {@code @Scheduled} jobs. A task is a record plus a scheduler job registered under a namespaced UUID, so
 * cancelling one can never touch a static job.
 *
 * <p>
 * Every task is written to a {@link ScheduledTaskStore} before it is reported as scheduled, and
 * removed from it when cancelled or when a one-time task retires. {@link #restore()} registers the
 * stored tasks again after a restart. A one-time task whose time passed while the agent was down is
 * marked {@link TaskStatus#MISSED} and never run; a schedule the scheduler cannot run is marked
 * {@link TaskStatus#INVALID}. Both stay listed until cancelled, so the owner can be told.
 *
 * <p>
 * A run replays the task into the conversation that scheduled it, through {@link AgentRunner}, with the
 * destination restored as the delivery context, and hands the reply to {@link WorkflowResultReadyEvent}
 * for whichever messaging channel the destination names. Delivery is best effort: a reply that was not
 * sent when the process died is not sent again.
 *
 * <p>
 * A one-time task runs at most once. Its start is counted in the record before the model is called, and the record goes
 * when the run ends, well or not. A record with a counted start that {@link #restore()} finds belongs to a run that a
 * restart cut: it becomes {@link TaskStatus#MISSED}, is never run again, and the owner is told once.
 *
 * <p>
 * While {@link AutonomyGate} is paused a task that comes due does not run. A recurring one waits for its next time, and a
 * one-time task becomes {@link TaskStatus#MISSED}, as if the agent had been down.
 *
 * <p>
 * A recurring task is bounded by {@link TasksConfig}: a firing past the runs of the day is skipped, and after enough
 * failures in a row the task becomes {@link TaskStatus#PAUSED} until the owner resumes it. What is counted is stored with
 * the task, so a restart does not forgive a failing one.
 */
@ApplicationScoped
public class DynamicTaskScheduler {

    public static final String ID_PREFIX = "qlawkus-task-";
    public static final int MAX_TASKS = 20;
    public static final int MAX_TASK_LENGTH = 500;
    public static final int MAX_DESTINATION_LENGTH = 200;
    public static final int MAX_CRON_LENGTH = 100;
    public static final long MAX_MINUTES = 525_600L;

    // Relative delays persist a UTC date in the existing schedule field. Unmarked records keep their local zone.
    private static final String UTC_PREFIX = "UTC ";
    private static final String MANUAL_PREFIX = "manual-";
    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final String REST = "rest";
    private static final Pattern LITERAL_FIELD = Pattern.compile("\\d+");
    private static final Pattern LITERAL_YEAR = Pattern.compile("\\d{4}");
    private static final int CRON_FIELDS_WITH_YEAR = 7;

    private final Scheduler scheduler;
    private final AgentRunner agentRunner;
    private final ConversationLifecycle lifecycle;
    private final AgentDeliveryContext delivery;
    private final Event<WorkflowResultReadyEvent> resultEvent;
    private final Event<ScheduledTaskFailedEvent> failedEvent;
    private final ConversationTurnGate gate;
    private final ScheduledTaskStore store;
    private final TaskAudit audit;
    private final ActivityLog activityLog;
    private final Supplier<ScheduledCrewStarter> crewStarter;
    private final AutonomyGate autonomy;
    private final TasksConfig limits;
    private final Clock clock;
    private final ZoneId zone;
    private final Map<String, ScheduledTask> tasks = new ConcurrentHashMap<>();
    private final Map<String, String> activeCrewIds = new ConcurrentHashMap<>();
    private final Map<String, LocalDate> limitedOn = new ConcurrentHashMap<>();
    private final Set<String> runningIds = ConcurrentHashMap.newKeySet();
    private volatile boolean stopping;

    DynamicTaskScheduler(Scheduler scheduler, AgentRunner agentRunner, ConversationLifecycle lifecycle,
            AgentDeliveryContext delivery, Event<WorkflowResultReadyEvent> resultEvent,
            Event<ScheduledTaskFailedEvent> failedEvent, AgentConfig config, ScheduledTaskStore store, TaskAudit audit) {
        this(scheduler, agentRunner, lifecycle, delivery, resultEvent, failedEvent, config, store, audit,
                ActivityLog.NOOP);
    }

    public DynamicTaskScheduler(Scheduler scheduler, AgentRunner agentRunner, ConversationLifecycle lifecycle,
            AgentDeliveryContext delivery,
            Event<WorkflowResultReadyEvent> resultEvent, Event<ScheduledTaskFailedEvent> failedEvent,
            AgentConfig config, ScheduledTaskStore store, TaskAudit audit, ActivityLog activityLog) {
        this(scheduler, agentRunner, lifecycle, delivery, resultEvent, failedEvent, config, store, audit, activityLog,
                (ScheduledCrewStarter) null);
    }

    public DynamicTaskScheduler(Scheduler scheduler, AgentRunner agentRunner, ConversationLifecycle lifecycle,
            AgentDeliveryContext delivery,
            Event<WorkflowResultReadyEvent> resultEvent, Event<ScheduledTaskFailedEvent> failedEvent,
            AgentConfig config, ScheduledTaskStore store, TaskAudit audit, ActivityLog activityLog,
            ScheduledCrewStarter crewStarter) {
        this(scheduler, agentRunner, lifecycle, delivery, resultEvent, failedEvent, config, store, audit, activityLog,
                () -> crewStarter, new ConversationTurnGate(), AutonomyGate.OPEN, null, Clock.systemUTC());
    }

    @Inject
    public DynamicTaskScheduler(Scheduler scheduler, AgentRunner agentRunner, ConversationLifecycle lifecycle,
            AgentDeliveryContext delivery,
            Event<WorkflowResultReadyEvent> resultEvent, Event<ScheduledTaskFailedEvent> failedEvent,
            AgentConfig config, ScheduledTaskStore store, TaskAudit audit, ActivityLog activityLog,
            Instance<ScheduledCrewStarter> crewStarters, ConversationTurnGate gate, AutonomyGate autonomy,
            TasksConfig limits) {
        this(scheduler, agentRunner, lifecycle, delivery, resultEvent, failedEvent, config, store, audit, activityLog,
                () -> crewStarters != null && crewStarters.isResolvable() ? crewStarters.get() : null, gate,
                autonomy, limits, Clock.systemUTC());
    }

    public DynamicTaskScheduler(Scheduler scheduler, AgentRunner agentRunner, ConversationLifecycle lifecycle,
            AgentDeliveryContext delivery,
            Event<WorkflowResultReadyEvent> resultEvent, Event<ScheduledTaskFailedEvent> failedEvent,
            AgentConfig config, ScheduledTaskStore store, TaskAudit audit, ActivityLog activityLog,
            Supplier<ScheduledCrewStarter> crewStarter, ConversationTurnGate gate, AutonomyGate autonomy,
            TasksConfig limits, Clock clock) {
        this.scheduler = scheduler;
        this.agentRunner = agentRunner;
        this.lifecycle = lifecycle;
        this.delivery = delivery;
        this.resultEvent = resultEvent;
        this.failedEvent = failedEvent;
        this.store = store;
        this.audit = audit;
        this.activityLog = activityLog == null ? ActivityLog.NOOP : activityLog;
        this.crewStarter = crewStarter;
        this.gate = gate;
        this.autonomy = autonomy;
        this.limits = limits;
        this.clock = clock;
        this.zone = ZoneId.of(config.timezone());
    }

    public synchronized TaskView create(String memoryId, TaskDestination destination, String task, String cron) {
        requireText(memoryId, "conversation", MAX_DESTINATION_LENGTH);
        requireText(task, "task", MAX_TASK_LENGTH);
        requireText(cron, "cron", MAX_CRON_LENGTH);
        return registerTask(memoryId, destination, task.strip(), null, Map.of(), cron.strip());
    }

    public synchronized TaskView createCrewTemplate(String memoryId, TaskDestination destination, String crewTemplate,
            Map<String, String> values, String cron) {
        requireText(memoryId, "conversation", MAX_DESTINATION_LENGTH);
        requireText(crewTemplate, "crewTemplate", MAX_CRON_LENGTH);
        requireText(cron, "cron", MAX_CRON_LENGTH);
        Map<String, String> cleanValues = copyValues(values);
        requireCrewStarter().validate(crewTemplate.strip(), cleanValues);
        return registerTask(memoryId, destination, null, crewTemplate.strip(), cleanValues, cron.strip());
    }

    private TaskView registerTask(String memoryId, TaskDestination destination, String task, String crewTemplate,
            Map<String, String> crewValues, String cron) {
        if (tasks.size() >= MAX_TASKS) {
            throw new IllegalStateException("at most " + MAX_TASKS + " scheduled tasks; cancel one first");
        }
        String id = ID_PREFIX + UUID.randomUUID();
        ScheduledTask scheduled = new ScheduledTask(id, memoryId, destination, task, cron,
                isOneShot(cron), Instant.now(), TaskStatus.ACTIVE, crewTemplate, crewValues);
        tasks.put(id, scheduled);
        Instant nextFire;
        try {
            nextFire = schedule(scheduled);
        } catch (IllegalArgumentException e) {
            tasks.remove(id);
            throw e;
        }
        try {
            store.save(scheduled);
        } catch (RuntimeException e) {
            tasks.remove(id);
            unschedule(id);
            removeRecordQuietly(id);
            throw new IllegalStateException("could not save the task, so it was not scheduled", e);
        }
        Log.infof("Scheduled agent task %s provider=%s cron=%s nextFire=%s oneShot=%s", id,
                destination.providerId(), scheduled.cron(), nextFire, scheduled.oneShot());
        record(scheduled, null, Stage.SCHEDULED, nextFire, null);
        return new TaskView(scheduled, nextFire);
    }

    public boolean hasTasks() {
        return !tasks.isEmpty();
    }

    public List<TaskView> list() {
        return tasks.values().stream()
                .sorted(Comparator.comparing(ScheduledTask::createdAt))
                .map(task -> new TaskView(task, nextFire(task.id())))
                .toList();
    }

    public synchronized boolean cancel(String id) {
        if (id == null || !id.startsWith(ID_PREFIX) || !tasks.containsKey(id)) {
            return false;
        }
        try {
            store.delete(id);
        } catch (RuntimeException e) {
            throw new IllegalStateException("could not remove the task record, so the task stays scheduled", e);
        }
        ScheduledTask cancelled = tasks.remove(id);
        activeCrewIds.remove(id);
        limitedOn.remove(id);
        scheduler.unscheduleJob(id);
        if (cancelled != null) {
            record(cancelled, null, Stage.CANCELLED, null, null);
        }
        Log.infof("Cancelled agent task %s", id);
        return true;
    }

    /** From here on a run may break only because the agent stops, which the next start tells the owner. */
    public void onStop(@Observes ShutdownEvent event) {
        stopping = true;
    }

    public void fire(String id) {
        ScheduledTask task = claim(id);
        if (task != null) {
            run(task, false);
        }
    }

    /**
     * Runs a task once now without moving its schedule, retiring a one-time task, counting toward
     * the daily limit, changing the failure count, or asking {@link AutonomyGate}.
     */
    public TaskRunResult runNow(String id) {
        ScheduledTask task;
        synchronized (this) {
            task = id == null ? null : tasks.get(id);
            if (task == null) {
                return TaskRunResult.of(TaskRunResult.Outcome.NOT_FOUND);
            }
            if (task.status() == TaskStatus.MISSED) {
                return TaskRunResult.of(TaskRunResult.Outcome.MISSED);
            }
            if (task.status() == TaskStatus.INVALID) {
                return TaskRunResult.of(TaskRunResult.Outcome.INVALID);
            }
            if (task.running() || !runningIds.add(id)) {
                return TaskRunResult.of(TaskRunResult.Outcome.ALREADY_RUNNING);
            }
        }
        return run(task, true);
    }

    private synchronized ScheduledTask claim(String id) {
        ScheduledTask task = tasks.get(id);
        if (task == null || task.status() != TaskStatus.ACTIVE || task.running() || overlaps(task)) {
            Log.debugf("Agent task %s is not due to run, nothing to do", id);
            return null;
        }
        if (autonomy.holds(AutonomySource.SCHEDULED_TASK)) {
            if (task.oneShot()) {
                miss(task);
            }
            return null;
        }
        ScheduledTask claimed = task.oneShot() ? claimOneShot(task) : claimRecurring(task);
        if (claimed != null) {
            runningIds.add(id);
        }
        return claimed;
    }

    /**
     * Whether a run asked for by the owner makes this firing redundant. Never for a one-time task: its only firing would
     * be lost, so it runs after the other one.
     */
    private boolean overlaps(ScheduledTask task) {
        return !task.oneShot() && runningIds.contains(task.id());
    }

    private ScheduledTask claimOneShot(ScheduledTask task) {
        unschedule(task.id());
        return start(task, today());
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(zone));
    }

    private ScheduledTask start(ScheduledTask task, LocalDate today) {
        ScheduledTask started = task.withRuns(task.runs().start(today));
        keep(started);
        return started;
    }

    private ScheduledTask claimRecurring(ScheduledTask task) {
        LocalDate today = today();
        int most = limits == null ? 0 : limits.maxRunsPerDay();
        if (most > 0 && task.runs().startedOn(today) >= most) {
            if (!today.equals(limitedOn.put(task.id(), today))) {
                Log.warnf("Agent task %s already ran %d times today, so it is skipped until tomorrow", task.id(), most);
                ActivityRecorder.recordSafely(activityLog, new ActivityEntry(clock.instant(), ActivityKind.SCHEDULED_TASK,
                        task.id(), "skipped", 0, task.destination().providerId(), task.memoryId()));
            }
            return null;
        }
        return start(task, today);
    }

    private void keep(ScheduledTask task) {
        tasks.put(task.id(), task);
        recordStatus(task);
    }

    private synchronized void succeeded(String id) {
        ScheduledTask task = tasks.get(id);
        if (task != null && task.runs().failures() > 0) {
            keep(task.withRuns(task.runs().withFailures(0)));
        }
    }

    /** Counts a failed run. Returns how many in a row paused the task, or 0 when it goes on. */
    private synchronized int failed(String id, UUID runId, String errorType) {
        ScheduledTask task = tasks.get(id);
        if (task == null || task.oneShot() || task.status() != TaskStatus.ACTIVE) {
            return 0;
        }
        int failures = task.runs().failures() + 1;
        ScheduledTask counted = task.withRuns(task.runs().withFailures(failures));
        int most = limits == null ? 0 : limits.pauseAfterFailures();
        if (most <= 0 || failures < most) {
            keep(counted);
            return 0;
        }
        unschedule(id);
        keep(counted.withStatus(TaskStatus.PAUSED));
        record(task, runId, Stage.PAUSED, null, errorType);
        Log.warnf("Agent task %s is paused after %d failed runs in a row, error=%s", id, failures, errorType);
        return failures;
    }

    /**
     * Lets a paused task run again, with its failures forgotten. Only the owner may ask for it, so no tool calls it.
     *
     * @return the task with its next run, or empty when no paused task has this id
     */
    public synchronized Optional<TaskView> resume(String id) {
        ScheduledTask task = id == null ? null : tasks.get(id);
        if (task == null || task.status() != TaskStatus.PAUSED) {
            return Optional.empty();
        }
        ScheduledTask resumed = task.withRuns(task.runs().withFailures(0)).withStatus(TaskStatus.ACTIVE);
        Instant nextFire = schedule(resumed);
        try {
            store.save(resumed);
        } catch (RuntimeException e) {
            unschedule(id);
            throw new IllegalStateException("could not save the task, so it stays paused", e);
        }
        tasks.put(id, resumed);
        record(resumed, null, Stage.RESUMED, nextFire, null);
        Log.infof("Agent task %s is resumed by the owner nextFire=%s", id, nextFire);
        return Optional.of(new TaskView(resumed, nextFire));
    }

    /**
     * Registers every stored task again, once per id. A task already in the registry is left alone, and
     * the task cap is never exceeded: the rest stay stored and are counted as held.
     */
    public synchronized TaskRestoreReport restore() {
        int restored = 0;
        int missed = 0;
        int invalid = 0;
        int held = 0;
        for (ScheduledTask stored : store.loadAll()) {
            if (tasks.containsKey(stored.id())) {
                continue;
            }
            if (tasks.size() >= MAX_TASKS) {
                held++;
                continue;
            }
            ScheduledTask restoredTask = restoreOne(stored);
            tasks.put(restoredTask.id(), restoredTask);
            if (stored.status() == TaskStatus.ACTIVE) {
                switch (restoredTask.status()) {
                    case ACTIVE -> {
                        restored++;
                        record(restoredTask, null, Stage.RESTORED, nextFire(stored.id()), null);
                    }
                    case MISSED -> {
                        missed++;
                        record(restoredTask, null, Stage.MISSED, null, null);
                        if (restoredTask.interrupted()) {
                            tellInterrupted(restoredTask);
                        }
                    }
                    case INVALID -> {
                        invalid++;
                        record(restoredTask, null, Stage.INVALID, null, null);
                    }
                    case PAUSED -> throw new IllegalStateException("a restore never pauses a task");
                }
            }
        }
        if (held > 0) {
            Log.warnf("%d stored agent task(s) held back by the cap of %d", held, MAX_TASKS);
        }
        return new TaskRestoreReport(restored, missed, invalid, held);
    }

    public String cronInMinutes(long minutes) {
        if (minutes < 1 || minutes > MAX_MINUTES) {
            throw new IllegalArgumentException("inMinutes must be between 1 and " + MAX_MINUTES);
        }
        ZonedDateTime at = ZonedDateTime.now(zone).plusMinutes(minutes).withZoneSameInstant(UTC);
        return UTC_PREFIX + String.format("%d %d %d %d %d ? %d", at.getSecond(), at.getMinute(), at.getHour(),
                at.getDayOfMonth(), at.getMonthValue(), at.getYear());
    }

    private static String cronExpression(String cron) {
        return cron.startsWith(UTC_PREFIX) ? cron.substring(UTC_PREFIX.length()) : cron;
    }

    private ZoneId cronZone(String cron) {
        return cron.startsWith(UTC_PREFIX) ? UTC : zone;
    }

    public ZoneId zone() {
        return zone;
    }

    /**
     * A cron with a year and literal fields for everything but the day of week fires exactly once. It is
     * the only shape the registry treats as one-shot, so a wildcard or a step always stays recurring.
     */
    public static boolean isOneShot(String cron) {
        String[] fields = cronExpression(cron).strip().split("\\s+");
        if (fields.length != CRON_FIELDS_WITH_YEAR || !"?".equals(fields[5])) {
            return false;
        }
        for (int index : new int[] { 0, 1, 2, 3, 4 }) {
            if (!LITERAL_FIELD.matcher(fields[index]).matches()) {
                return false;
            }
        }
        return LITERAL_YEAR.matcher(fields[6]).matches();
    }

    static void requireText(String value, String name, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        if (value.strip().length() > maxLength) {
            throw new IllegalArgumentException(name + " must be at most " + maxLength + " characters");
        }
    }

    private ScheduledTask restoreOne(ScheduledTask loaded) {
        ScheduledTask stored = loaded.destination() == null ? withNoDestination(loaded) : loaded;
        if (stored.status() != TaskStatus.ACTIVE) {
            return stored;
        }
        if (loaded.destination() == null) {
            ScheduledTask invalid = stored.withStatus(TaskStatus.INVALID);
            scheduler.unscheduleJob(stored.id());
            recordStatus(invalid);
            Log.warnf("Agent task %s has no destination to deliver to, so it is marked invalid", stored.id());
            return invalid;
        }
        TaskStatus outcome = stored.running() ? TaskStatus.MISSED : reschedule(stored);
        if (outcome == TaskStatus.ACTIVE) {
            return stored;
        }
        ScheduledTask changed = stored.withStatus(outcome);
        recordStatus(changed);
        if (changed.interrupted()) {
            Log.warnf("Agent task %s was running when the agent stopped and is not run again", stored.id());
        } else if (outcome == TaskStatus.MISSED) {
            Log.infof("Agent task %s was due while the agent was down and was not run", stored.id());
        } else {
            Log.warnf("Agent task %s has a schedule that cannot run, so it is marked invalid", stored.id());
        }
        return changed;
    }

    private void tellInterrupted(ScheduledTask task) {
        if (!TaskDestination.CONVERSATION.equals(task.destination())) {
            failedEvent.fireAsync(ScheduledTaskFailedEvent.interrupted(task.id(), task.destination()));
        }
    }

    private static ScheduledTask withNoDestination(ScheduledTask task) {
        return new ScheduledTask(task.id(), task.memoryId(), TaskDestination.NONE, task.task(), task.cron(),
                task.oneShot(), task.createdAt(), task.status(), task.crewTemplate(), task.crewValues(), task.runs());
    }

    private TaskStatus reschedule(ScheduledTask stored) {
        scheduler.unscheduleJob(stored.id());
        if (isOneShot(stored.cron())) {
            Optional<Instant> fireAt = oneShotFireTime(stored.cron());
            if (fireAt.isEmpty()) {
                return TaskStatus.INVALID;
            }
            if (!fireAt.get().isAfter(Instant.now())) {
                return TaskStatus.MISSED;
            }
        }
        try {
            schedule(stored);
            return TaskStatus.ACTIVE;
        } catch (IllegalArgumentException e) {
            return TaskStatus.INVALID;
        }
    }

    private Optional<Instant> oneShotFireTime(String cron) {
        String[] fields = cronExpression(cron).strip().split("\\s+");
        try {
            LocalDateTime at = LocalDateTime.of(
                    Integer.parseInt(fields[6]), Integer.parseInt(fields[4]), Integer.parseInt(fields[3]),
                    Integer.parseInt(fields[2]), Integer.parseInt(fields[1]), Integer.parseInt(fields[0]));
            return Optional.of(at.atZone(cronZone(cron)).toInstant());
        } catch (DateTimeException | NumberFormatException e) {
            return Optional.empty();
        }
    }

    private void recordStatus(ScheduledTask task) {
        try {
            store.save(task);
        } catch (RuntimeException e) {
            Log.warnf(e, "Could not record that agent task %s is %s", task.id(), task.status());
        }
    }

    private Instant schedule(ScheduledTask task) {
        Trigger trigger;
        try {
            trigger = scheduler.newJob(task.id())
                    .setCron(cronExpression(task.cron()))
                    .setTimeZone(cronZone(task.cron()).getId())
                    .setConcurrentExecution(Scheduled.ConcurrentExecution.SKIP)
                    .setTask(execution -> fire(task.id()))
                    .schedule();
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("cron is not a valid schedule: " + task.cron(), e);
        }
        Instant nextFire = trigger == null ? null : trigger.getNextFireTime();
        if (nextFire == null) {
            scheduler.unscheduleJob(task.id());
            throw new IllegalArgumentException("cron never fires again: " + task.cron());
        }
        return nextFire;
    }

    private void unschedule(String id) {
        scheduler.unscheduleJob(id);
    }

    private void removeRecordQuietly(String id) {
        try {
            store.delete(id);
        } catch (RuntimeException e) {
            Log.warnf(e, "Could not remove the record of agent task %s after a failed save", id);
        }
    }

    private Instant nextFire(String id) {
        Trigger trigger = scheduler.getScheduledJob(id);
        return trigger == null ? null : trigger.getNextFireTime();
    }

    private void miss(ScheduledTask task) {
        ScheduledTask missed = task.withStatus(TaskStatus.MISSED);
        tasks.put(task.id(), missed);
        unschedule(task.id());
        recordStatus(missed);
        record(missed, null, Stage.MISSED, null, null);
        Log.infof("Agent task %s was due while autonomous work had to wait and was not run", task.id());
    }

    private synchronized void retire(String id) {
        if (tasks.remove(id) == null) {
            return;
        }
        activeCrewIds.remove(id);
        try {
            store.delete(id);
        } catch (RuntimeException e) {
            Log.errorf(e, "Could not remove the record of one-time agent task %s", id);
        }
    }

    private TaskRunResult run(ScheduledTask task, boolean manual) {
        UUID runId = UUID.randomUUID();
        TaskDestination destination = task.destination();
        ManagedContext requests = Arc.container().requestContext();
        boolean activated = false;
        boolean stays = TaskDestination.CONVERSATION.equals(destination);
        JobLog.Run run = null;
        long startedNanos = System.nanoTime();
        String activityOutcome = "failed";
        boolean cut = false;
        try {
            activated = !requests.isActive();
            if (activated) {
                requests.activate();
            }
            delivery.set(task.memoryId(), stays ? REST : destination.providerId(),
                    stays ? null : destination.chatId(), destination.threadId(), true);
            run = JobLog.start(task.id()).count("destination", destination.providerId());
            record(task, runId, Stage.STARTED, null, null, manual);
            if (task.isCrewTemplate()) {
                ScheduledCrewStarter starter = requireCrewStarter();
                String previousCrewId = activeCrewIds.get(task.id());
                if (previousCrewId != null && !starter.isActive(previousCrewId)) {
                    activeCrewIds.remove(task.id(), previousCrewId);
                    previousCrewId = null;
                }
                if (previousCrewId == null) {
                    previousCrewId = starter.activeCrew(task.id()).orElse(null);
                    if (previousCrewId != null) {
                        activeCrewIds.put(task.id(), previousCrewId);
                    }
                }
                if (previousCrewId != null) {
                    Log.infof("Scheduled crew skipped for task %s (previous crew still active: %s)",
                            task.id(), previousCrewId);
                    run.count("outcome", "skipped").finish();
                    activityOutcome = "skipped";
                    return TaskRunResult.of(TaskRunResult.Outcome.SKIPPED);
                }
                String crewId = TaskAudit.callAs(runId, () -> starter.start(
                        task.crewTemplate(), task.crewValues(), task.memoryId(), destination, task.id()));
                activeCrewIds.put(task.id(), crewId);
                if (!manual) {
                    succeeded(task.id());
                }
                record(task, runId, Stage.QUEUED, null, null, manual);
                run.count("outcome", "queued").finish();
                activityOutcome = "queued";
                return TaskRunResult.of(TaskRunResult.Outcome.QUEUED);
            }
            String response = gate.exclusively(task.memoryId(), () -> {
                lifecycle.beforeBackgroundTurn(task.memoryId());
                return TaskAudit.callAs(runId, () -> WorkloadContext.callAs(WorkloadContext.INTERACTIVE,
                        () -> agentRunner.chat(task.memoryId(),
                                ScheduledTaskPrompt.render(task.id(), task.task(), ZonedDateTime.now(zone)))));
            });
            if (!manual) {
                succeeded(task.id());
            }
            if (response == null || response.isBlank()) {
                record(task, runId, Stage.NO_REPLY, null, null, manual);
                run.count("outcome", "no-reply").finish();
                activityOutcome = "no-reply";
                return TaskRunResult.of(TaskRunResult.Outcome.NO_REPLY);
            }
            if (stays) {
                record(task, runId, Stage.KEPT, null, null, manual);
                run.count("outcome", "kept").finish();
                activityOutcome = "kept";
                return TaskRunResult.of(TaskRunResult.Outcome.KEPT);
            }
            record(task, runId, Stage.QUEUED, null, null, manual);
            resultEvent.fireAsync(
                    new WorkflowResultReadyEvent(MessageOrigin.SCHEDULED_TASK, destination.providerId(), destination.chatId(),
                            destination.threadId(), response, task.id(), runId));
            run.count("outcome", "queued").finish();
            activityOutcome = "queued";
            return TaskRunResult.of(TaskRunResult.Outcome.QUEUED);
        } catch (RuntimeException e) {
            Optional<SpendLimitReachedException> refusal = SpendLimitReachedException.in(e);
            if ((manual || !task.oneShot()) && refusal.isPresent()) {
                Log.infof("Agent task %s stopped at the spending limit, and runs again at its next time", task.id());
                if (run != null) {
                    run.count("outcome", "skipped").finish();
                }
                activityOutcome = "skipped";
                return TaskRunResult.of(TaskRunResult.Outcome.SPEND_LIMIT, refusal.get().getMessage());
            }
            if (!manual && task.oneShot() && stopping) {
                Log.infof("Agent task %s was cut because the agent is stopping", task.id());
                if (run != null) {
                    run.fail(e);
                }
                activityOutcome = "interrupted";
                cut = true;
                return TaskRunResult.of(TaskRunResult.Outcome.FAILED, e.getClass().getSimpleName());
            }
            String errorType = e.getClass().getSimpleName();
            record(task, runId, Stage.EXECUTION_FAILED, null, errorType, manual);
            if (run != null) {
                run.fail(e);
            }
            int pausedAfter = manual ? 0 : failed(task.id(), runId, errorType);
            if (!stays) {
                failedEvent.fireAsync(
                        new ScheduledTaskFailedEvent(task.id(), runId, destination, errorType, pausedAfter));
            }
            return TaskRunResult.of(TaskRunResult.Outcome.FAILED, errorType);
        } finally {
            runningIds.remove(task.id());
            if (!manual && task.oneShot() && !cut) {
                retire(task.id());
            }
            long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
            String loggedOutcome = manual ? MANUAL_PREFIX + activityOutcome : activityOutcome;
            ActivityRecorder.recordSafely(activityLog, new ActivityEntry(Instant.now(),
                    ActivityKind.SCHEDULED_TASK, task.id(), loggedOutcome, durationMs,
                    destination.providerId(), task.memoryId()));
            delivery.clear();
            if (activated) {
                requests.terminate();
            }
        }
    }

    private ScheduledCrewStarter requireCrewStarter() {
        ScheduledCrewStarter starter = crewStarter == null ? null : crewStarter.get();
        if (starter == null) {
            throw new IllegalStateException("scheduled crew templates require the specialists capability");
        }
        return starter;
    }

    private static Map<String, String> copyValues(Map<String, String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> clean = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : raw.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                throw new IllegalArgumentException("placeholder names and values must not be null");
            }
            clean.put(entry.getKey(), entry.getValue());
        }
        return Map.copyOf(clean);
    }

    private void record(ScheduledTask task, UUID runId, Stage stage, Instant nextFire, String errorType) {
        record(task, runId, stage, nextFire, errorType, false);
    }

    private void record(ScheduledTask task, UUID runId, Stage stage, Instant nextFire, String errorType, boolean manual) {
        audit.record(new TaskAuditEvent(task.id(), runId, task.destination().providerId(), stage,
                nextFire, errorType, null, null, null, manual));
    }
}
