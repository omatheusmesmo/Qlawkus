package dev.omatheusmesmo.qlawkus.it.console;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.heartbeat.HeartbeatAlarm;
import dev.omatheusmesmo.qlawkus.heartbeat.HeartbeatService;
import dev.omatheusmesmo.qlawkus.heartbeat.HeartbeatSettings;
import dev.omatheusmesmo.qlawkus.heartbeat.SchedulerHeartbeatAlarm;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.test.junit.QuarkusTest;

/** Pins the wake-up against the real scheduler. */
@QuarkusTest
class HeartbeatAlarmTest {

    private static final String JOB = "agent-heartbeat";

    @Inject
    HeartbeatAlarm alarm;

    @Inject
    HeartbeatService heartbeat;

    @Inject
    Scheduler scheduler;

    @AfterEach
    void disable() {
        heartbeat.configure(new HeartbeatSettings(false, 30, "Inspect schedules.", null));
        alarm.wakeAt(null, () -> {
        });
    }

    @Test
    void theSchedulerHoldsAWakeUpOnlyWhileTheHeartbeatIsOn() {
        heartbeat.configure(new HeartbeatSettings(true, 20, "Inspect schedules.", null));
        assertNotNull(scheduler.getScheduledJob(JOB));
        assertNull(scheduler.getScheduledJob(JOB).getPreviousFireTime());

        heartbeat.configure(new HeartbeatSettings(false, 20, "Inspect schedules.", null));
        assertNull(scheduler.getScheduledJob(JOB));
    }

    @Test
    void anEarlierTimeReplacesTheOldOneAndNothingRingsBeforeItIsDue() throws InterruptedException {
        BlockingQueue<Instant> old = new LinkedBlockingQueue<>();
        BlockingQueue<Instant> rings = new LinkedBlockingQueue<>();
        Instant due = Instant.now().plusSeconds(4);
        alarm.wakeAt(Instant.now().plusSeconds(3), () -> old.add(Instant.now()));
        alarm.wakeAt(due, () -> rings.add(Instant.now()));

        Instant first = rings.poll(8, TimeUnit.SECONDS);
        assertNotNull(first);
        assertFalse(first.isBefore(due), first + " before " + due);
        assertEquals(0, old.size());
    }

    @Test
    void aDisabledSchedulerNeverFailsTheHeartbeatSettings() {
        Scheduler disabled = mock(Scheduler.class);
        when(disabled.newJob(JOB)).thenThrow(new IllegalStateException("Scheduler was not started"));
        when(disabled.unscheduleJob(JOB)).thenThrow(new IllegalStateException("Scheduler was not started"));
        HeartbeatAlarm onDisabled = new SchedulerHeartbeatAlarm(disabled);

        assertDoesNotThrow(() -> onDisabled.wakeAt(Instant.now(), () -> {
        }));
        assertDoesNotThrow(() -> onDisabled.wakeAt(null, () -> {
        }));
    }

    @Test
    void aBeatThatWasNotTakenIsOfferedAgainUntilTheAlarmIsCancelled() throws InterruptedException {
        BlockingQueue<Instant> rings = new LinkedBlockingQueue<>();
        alarm.wakeAt(Instant.now().minusSeconds(60), () -> rings.add(Instant.now()));
        assertNotNull(rings.poll(5, TimeUnit.SECONDS));
        assertNotNull(rings.poll(15, TimeUnit.SECONDS));

        alarm.wakeAt(null, () -> {
        });
        assertNull(scheduler.getScheduledJob(JOB));
    }
}
