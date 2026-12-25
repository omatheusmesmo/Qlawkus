package dev.omatheusmesmo.qlawkus.heartbeat;

import java.time.Duration;
import java.time.Instant;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import io.quarkus.logging.Log;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduler;

/**
 * Holds the wake-up as a delayed scheduler job, which costs one comparison per scheduler check until it is
 * due and follows the wall clock, so a machine that slept past the due time wakes the heartbeat at once.
 */
@ApplicationScoped
public class SchedulerHeartbeatAlarm implements HeartbeatAlarm {

    private static final String IDENTITY = "agent-heartbeat";
    private static final String OFFER_AGAIN_EVERY = "10s";

    private final Scheduler scheduler;

    @Inject
    public SchedulerHeartbeatAlarm(Scheduler scheduler) {
        this.scheduler = scheduler;
    }

    @Override
    public synchronized void wakeAt(Instant due, Runnable beat) {
        if (!scheduler.isStarted()) {
            if (due != null) {
                Log.warn("The heartbeat is on but never runs, because the scheduler is disabled (quarkus.scheduler.enabled).");
            }
            return;
        }
        scheduler.unscheduleJob(IDENTITY);
        if (due == null) {
            return;
        }
        scheduler.newJob(IDENTITY)
                .setDelayed(delayUntil(due).toString())
                .setInterval(OFFER_AGAIN_EVERY)
                .setConcurrentExecution(Scheduled.ConcurrentExecution.SKIP)
                .setTask(execution -> beat.run(), true)
                .schedule();
    }

    /**
     * The scheduler counts the delay from the start of the current second, so one more second keeps the
     * wake-up from coming before the due time.
     */
    private static Duration delayUntil(Instant due) {
        Duration remaining = Duration.between(Instant.now(), due);
        return Duration.ofMillis(Math.max(0, remaining.toMillis()) + 1000);
    }
}
