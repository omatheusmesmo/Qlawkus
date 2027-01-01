package dev.omatheusmesmo.qlawkus.routine;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Locale;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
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
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.session.SessionOrigin;
import dev.omatheusmesmo.qlawkus.session.SessionRequest;
import dev.omatheusmesmo.qlawkus.session.SessionResolver;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;

/**
 * Runs one routine: asks the agent for the report on the batch workload, bound to the owner's most
 * recent chat so the tools of the turn and the owner's reply both land in that conversation, and
 * delivers the answer there. A routine never fails silently: a run with nothing to say, or one that
 * throws, tells the owner so, naming the exception class and never its message. A failed run is not
 * retried.
 */
@ApplicationScoped
public class RoutineRunner {

    private final RoutinesConfig config;
    private final SessionResolver sessions;
    private final AgentRunner agent;

    private final ConversationLifecycle lifecycle;
    private final AgentDeliveryContext delivery;
    private final OwnerChatDirectory owners;
    private final Event<WorkflowResultReadyEvent> results;
    private final AgentMeters meters;
    private final ActivityLog activityLog;
    private final ConversationTurnGate gate;
    private final AutonomyGate autonomy;

    @Inject
    public RoutineRunner(RoutinesConfig config, SessionResolver sessions, AgentRunner agent, ConversationLifecycle lifecycle,
            AgentDeliveryContext delivery, OwnerChatDirectory owners, Event<WorkflowResultReadyEvent> results,
            AgentMeters meters, ActivityLog activityLog, ConversationTurnGate gate, AutonomyGate autonomy) {
        this.config = config;
        this.sessions = sessions;
        this.agent = agent;
        this.lifecycle = lifecycle;
        this.delivery = delivery;
        this.owners = owners;
        this.results = results;
        this.meters = meters;
        this.activityLog = activityLog;
        this.gate = gate;
        this.autonomy = autonomy;
    }

    private record Execution(RoutineOutcome outcome, String destination, String conversationId) {
    }

    /** The scheduled firing: does nothing while the owner has the routine switched off or autonomous work paused. */
    public RoutineOutcome runScheduled(Routine routine) {
        if (!enabled(routine)) {
            return RoutineOutcome.DISABLED;
        }
        if (autonomy.holds(AutonomySource.ROUTINE)) {
            return RoutineOutcome.PAUSED;
        }
        return runNow(routine);
    }

    /** What the routine would do now. Nothing runs and nothing is written. */
    public RoutineView view(Routine routine) {
        boolean weekly = routine == Routine.WEEKLY;
        return new RoutineView(routine, enabled(routine), weekly ? config.weekly().cron() : config.morning().cron(),
                timeZone(routine), prompt(routine), owners.mostRecent());
    }

    /** Runs the routine whether or not it is switched on, so the owner can see what it says. */
    public RoutineOutcome runNow(Routine routine) {
        long startedAt = System.nanoTime();
        JobLog.Run run = JobLog.start(routine.job());
        Execution execution = execute(routine, run);
        RoutineOutcome outcome = execution.outcome();
        String outcomeName = outcome.name().toLowerCase(Locale.ROOT);
        run.count("outcome", outcomeName).finish();
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);
        meters.job(routine.job(), elapsed, outcome == RoutineOutcome.SENT ? 1 : 0, outcome != RoutineOutcome.FAILED);
        ActivityRecorder.recordSafely(activityLog, new ActivityEntry(Instant.now(), ActivityKind.ROUTINE,
                routine.job(), outcomeName, elapsed.toMillis(), execution.destination(), execution.conversationId()));
        return outcome;
    }

    private Execution execute(Routine routine, JobLog.Run run) {
        Optional<OwnerChat> chat = owners.mostRecent();
        if (chat.isEmpty()) {
            return new Execution(RoutineOutcome.NO_DESTINATION, null, null);
        }
        OwnerChat destination = chat.get();
        String memoryId = sessions
                .resolve(SessionRequest.of(SessionOrigin.ROUTINE, destination.providerId(), destination.chatId())).id();
        ManagedContext requests = Arc.container().requestContext();
        boolean activated = !requests.isActive();
        if (activated) {
            requests.activate();
        }
        delivery.set(memoryId, destination.providerId(), destination.chatId(), true);
        try {
            String reply = gate.exclusively(memoryId, () -> {
                lifecycle.beforeBackgroundTurn(memoryId);
                return WorkloadContext.callAs(WorkloadContext.BATCH, () -> agent.chat(memoryId, prompt(routine)));
            });
            if (reply == null || reply.isBlank()) {
                send(destination, "Your " + routine.title() + " ran, but I came back with nothing to report. "
                        + "Ask me for it and I will try again.");
                return new Execution(RoutineOutcome.NO_REPORT, destination.providerId(), memoryId);
            }
            send(destination, reply);
            return new Execution(RoutineOutcome.SENT, destination.providerId(), memoryId);
        } catch (RuntimeException e) {
            run.fail(e);
            send(destination, "I could not produce your " + routine.title() + " (" + e.getClass().getSimpleName()
                    + "). Ask me for it and I will try again.");
            return new Execution(RoutineOutcome.FAILED, destination.providerId(), memoryId);
        } finally {
            delivery.clear();
            if (activated) {
                requests.terminate();
            }
        }
    }

    private void send(OwnerChat destination, String text) {
        results.fireAsync(
                new WorkflowResultReadyEvent(MessageOrigin.ROUTINE, destination.providerId(), destination.chatId(), text));
    }

    private boolean enabled(Routine routine) {
        return routine == Routine.WEEKLY ? config.weekly().enabled() : config.morning().enabled();
    }

    private String timeZone(Routine routine) {
        return routine == Routine.WEEKLY ? config.weekly().timeZone() : config.morning().timeZone();
    }

    private String prompt(Routine routine) {
        ZoneId zone = ZoneId.of(timeZone(routine));
        Optional<String> custom = routine == Routine.WEEKLY ? config.weekly().prompt() : config.morning().prompt();
        return RoutinePrompts.build(routine, ZonedDateTime.now(zone), custom, config.morning().abandonedAfterDays());
    }
}
