package dev.omatheusmesmo.qlawkus.heartbeat;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.heartbeat.HeartbeatRun.Outcome;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.task.OwnerNoticeDelivery;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.quarkus.runtime.StartupEvent;
import tools.jackson.databind.json.JsonMapper;

class HeartbeatServiceTest {

    @TempDir
    Path directory;

    @Test
    void inMatrixModeThePromptSaysOnlyWhatTheOwnerHasNotAllowedAndDeletesAndSendsWait() {
        var matrix = new Fixture();
        var matrixHeartbeat = matrix.service();
        matrixHeartbeat.configure(new HeartbeatSettings(true, 1, "Watch the build.", null));
        matrix.minute(matrixHeartbeat);
        String matrixPrompt = matrix.prompts.get(0);
        assertFalse(matrixPrompt.contains("A tool that changes something waits"));
        assertTrue(matrixPrompt.contains("deletes or sends"));
    }

    @Test
    void inReadOnlyModeThePromptKeepsTheOriginalSentence() {
        var readOnly = new Fixture();
        readOnly.unattended = HeartbeatUnattended.READ_ONLY;
        var readOnlyHeartbeat = readOnly.service();
        readOnlyHeartbeat.configure(new HeartbeatSettings(true, 1, "Watch the build.", null));
        readOnly.minute(readOnlyHeartbeat);
        String readOnlyPrompt = readOnly.prompts.get(0);
        assertTrue(readOnlyPrompt.contains("A tool that changes something waits for the owner's approval, so prefer reading."));
        assertFalse(readOnlyPrompt.contains("deletes or sends"));
    }

    @Test
    void runsTheOwnerPromptAsATurnEveryThirtyMinutesAndDropsAnAcknowledgement() {
        var fixture = new Fixture();
        var heartbeat = fixture.service();
        assertTrue(heartbeat.status().settings().enabled());
        assertEquals(HeartbeatConfig.DEFAULT_PROMPT, heartbeat.status().settings().prompt());
        fixture.clock.advance(Duration.ofMinutes(29));
        heartbeat.tick();
        assertEquals(0, fixture.turnCalls.get());

        heartbeat.configure(new HeartbeatSettings(true, 1, "Check the logs and the traces.", null));
        fixture.minute(heartbeat);
        assertEquals(Outcome.NO_OP, heartbeat.status().lastRun().outcome());
        assertEquals(2, heartbeat.status().lastRun().taskIssues());
        assertEquals(1, fixture.turnCalls.get());
        String prompt = fixture.prompts.get(0);
        assertTrue(prompt.contains("Check the logs and the traces."));
        assertTrue(prompt.contains("HEARTBEAT_OK"));
        assertTrue(prompt.contains("scheduled tasks: 3"));
        assertTrue(prompt.contains("with problems: 2"));
        assertFalse(prompt.contains("fixture-owner-chat"));
        assertEquals(0, fixture.delivery.sends.get());
        assertEquals(1.0, fixture.meters.counter(AgentMeters.HEARTBEAT_RUNS, "outcome", "no_op").count());
    }

    @Test
    void theDefaultChecklistCallsTheModelOnlyWhenAScheduledTaskHasAProblem() {
        var fixture = new Fixture();
        var heartbeat = fixture.service();
        heartbeat.configure(new HeartbeatSettings(true, 1, HeartbeatConfig.DEFAULT_PROMPT, null));
        fixture.observed.set(new HeartbeatObservations(3, 0, true));
        fixture.minute(heartbeat);
        assertEquals(Outcome.NO_OP, heartbeat.status().lastRun().outcome());
        assertEquals(0, heartbeat.status().lastRun().taskIssues());
        assertEquals(0, fixture.turnCalls.get());

        fixture.observed.set(new HeartbeatObservations(3, 1, true));
        fixture.minute(heartbeat);
        assertEquals(1, fixture.turnCalls.get());

        heartbeat.configure(new HeartbeatSettings(true, 1, "Watch the build.", null));
        fixture.observed.set(new HeartbeatObservations(3, 0, true));
        fixture.minute(heartbeat);
        assertEquals(2, fixture.turnCalls.get(), "a checklist of the owner always reaches the model");
    }

    @Test
    void anAlertWithoutADestinationStaysLocal() {
        var fixture = new Fixture();
        var heartbeat = fixture.service();
        heartbeat.configure(new HeartbeatSettings(true, 1, "Watch the logs.", null));
        fixture.reply.set(() -> "Error spike in the scheduler.");
        fixture.minute(heartbeat);
        assertEquals(Outcome.OBSERVED, heartbeat.status().lastRun().outcome());
        assertNull(fixture.destinations.get(0));
        assertEquals(0, fixture.delivery.sends.get());
    }

    @Test
    void sendsAnAlertToTheBoundChatOnceAndRepeatsItOnlyAfterACleanRun() {
        var fixture = new Fixture();
        var heartbeat = fixture.service();
        assertThrows(IllegalArgumentException.class,
                () -> heartbeat.configure(new HeartbeatSettings(true, 1, "Watch the logs.", "unknown")));
        heartbeat.configure(new HeartbeatSettings(true, 1, "Watch the logs.", "discord"));
        fixture.reply.set(() -> "Error spike in the scheduler.");
        fixture.minute(heartbeat);
        assertEquals(Outcome.NOTIFIED, heartbeat.status().lastRun().outcome());
        var destination = new TaskDestination("discord", "fixture-owner-chat");
        assertEquals(destination, fixture.delivery.target);
        assertEquals(destination, fixture.destinations.get(0));
        assertEquals(CardKind.HEARTBEAT, fixture.delivery.lastNotice.kind());
        assertEquals("Error spike in the scheduler.", fixture.delivery.lastNotice.lines().get(0).value());

        var restored = fixture.service();
        restored.tick();
        assertEquals(1, fixture.turnCalls.get());
        fixture.minute(restored);
        assertEquals(Outcome.DUPLICATE, restored.status().lastRun().outcome());
        assertEquals(1, fixture.delivery.sends.get());

        fixture.reply.set(() -> "HEARTBEAT_OK");
        fixture.minute(restored);
        assertEquals(Outcome.NO_OP, restored.status().lastRun().outcome());
        fixture.reply.set(() -> "Error spike in the scheduler.");
        fixture.minute(restored);
        assertEquals(Outcome.NOTIFIED, restored.status().lastRun().outcome());
        assertEquals(2, fixture.delivery.sends.get());

        fixture.chats.remember("discord", "different-fixture-chat");
        fixture.reply.set(() -> "A different problem.");
        fixture.minute(restored);
        assertEquals(Outcome.DESTINATION_UNAVAILABLE, restored.status().lastRun().outcome());
        assertEquals(2, fixture.delivery.sends.get());
    }

    @Test
    void capsAnAlertToWhatAChatAccepts() {
        var fixture = new Fixture();
        var heartbeat = fixture.service();
        heartbeat.configure(new HeartbeatSettings(true, 1, "Watch the logs.", "discord"));
        fixture.reply.set(() -> "x".repeat(5000));
        fixture.minute(heartbeat);
        assertEquals(Outcome.NOTIFIED, heartbeat.status().lastRun().outcome());
        assertTrue(fixture.delivery.lastNotice.lines().get(0).value().length() <= 1800);
    }

    @Test
    void aFailedTurnBacksOffAndNeverRaisesTheOwnersChat() {
        var fixture = new Fixture();
        var heartbeat = fixture.service();
        heartbeat.configure(new HeartbeatSettings(true, 1, "Watch the logs.", "discord"));
        fixture.reply.set(() -> {
            throw new IllegalStateException("provider down fixture");
        });
        fixture.minute(heartbeat);
        assertEquals(Outcome.TURN_FAILED, heartbeat.status().lastRun().outcome());
        assertEquals(fixture.clock.instant().plus(Duration.ofMinutes(2)), heartbeat.status().nextRun());
        assertEquals(0, fixture.delivery.sends.get());
    }

    @Test
    void consumesDailyBudgetBeforeATurn() {
        var fixture = new Fixture();
        fixture.dailyRuns = 1;
        var heartbeat = fixture.service();
        heartbeat.configure(new HeartbeatSettings(true, 1, "Check for scheduling issues.", "discord"));
        fixture.minute(heartbeat);
        assertEquals(Outcome.NO_OP, heartbeat.status().lastRun().outcome());
        assertEquals(0, heartbeat.status().remainingDailyRuns());

        fixture.minute(heartbeat);
        assertEquals(Outcome.BUDGET_EXHAUSTED, heartbeat.status().lastRun().outcome());
        assertEquals(1, fixture.turnCalls.get());
        assertEquals(Instant.parse("2026-11-24T00:00:00Z"), heartbeat.status().nextRun());
        var recovered = fixture.service();
        assertEquals(0, recovered.status().remainingDailyRuns());
        fixture.clock.now = Instant.parse("2026-11-24T00:01:00Z");
        recovered.tick();
        assertEquals(2, fixture.turnCalls.get());
    }

    @Test
    void aPausedBeatIsSkippedWithoutSpendingTheBudgetAndOneBeatFollowsTheResume() {
        var fixture = new Fixture();
        var heartbeat = fixture.service();
        heartbeat.configure(new HeartbeatSettings(true, 1, "Watch the logs.", "discord"));
        fixture.paused.set(true);

        fixture.minute(heartbeat);
        fixture.minute(heartbeat);

        assertEquals(0, fixture.turnCalls.get());
        assertEquals(24, heartbeat.status().remainingDailyRuns());
        assertNull(heartbeat.status().lastRun());
        assertEquals(fixture.clock.instant().plus(Duration.ofMinutes(1)), heartbeat.status().nextRun());

        fixture.paused.set(false);
        heartbeat.tick();
        assertEquals(0, fixture.turnCalls.get());
        fixture.minute(heartbeat);
        assertEquals(1, fixture.turnCalls.get());
    }

    @Test
    void failedDeliveryBacksOffAndDoesNotReplayAnUncertainSend() {
        var fixture = new Fixture();
        fixture.reply.set(() -> "Error spike in the scheduler.");
        fixture.delivery.fail = true;
        var heartbeat = fixture.service();
        heartbeat.configure(new HeartbeatSettings(true, 1, "Notify me about problems.", "discord"));

        fixture.minute(heartbeat);
        assertEquals(Outcome.DELIVERY_FAILED, heartbeat.status().lastRun().outcome());
        assertEquals(fixture.clock.instant().plus(Duration.ofMinutes(2)), heartbeat.status().nextRun());
        fixture.minute(heartbeat);
        assertEquals(1, fixture.turnCalls.get());

        fixture.delivery.fail = false;
        fixture.minute(heartbeat);
        assertEquals(Outcome.DUPLICATE, heartbeat.status().lastRun().outcome());
        assertEquals(1, fixture.delivery.sends.get());
    }

    @Test
    void rejectsOverlapAndChoosesTheNextIntervalAfterAFinishedRun() throws Exception {
        var fixture = new Fixture();
        fixture.executor = Thread::startVirtualThread;
        var entered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        fixture.beforeTurn = () -> {
            entered.countDown();
            try {
                assertTrue(resume.await(4, TimeUnit.SECONDS));
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(failure);
            }
        };
        var heartbeat = fixture.service();
        heartbeat.configure(new HeartbeatSettings(true, 1, "Inspect schedules.", null));
        fixture.clock.advance(Duration.ofMinutes(1));
        Thread first = Thread.startVirtualThread(heartbeat::tick);
        try {
            assertTrue(entered.await(4, TimeUnit.SECONDS));
            fixture.clock.advance(Duration.ofMinutes(4));
            heartbeat.tick();
            assertEquals(Outcome.RUNNING, heartbeat.status().lastRun().outcome());
            assertEquals(1, fixture.turnCalls.get());
            assertEquals(1.0, fixture.meters.counter(AgentMeters.HEARTBEAT_RUNS, "outcome", "overlap_skipped").count());
        } finally {
            resume.countDown();
            first.join(Duration.ofSeconds(4));
        }
        assertEquals(Outcome.TIMEOUT, heartbeat.status().lastRun().outcome());
        assertEquals(fixture.clock.instant().plus(Duration.ofMinutes(2)), heartbeat.status().nextRun());
    }

    @Test
    void interruptedRunIsRecoveredWithoutCatchup() throws Exception {
        var fixture = new Fixture();
        var heartbeat = fixture.service();
        heartbeat.configure(new HeartbeatSettings(true, 1, "Inspect schedules.", null));
        var current = fixture.state.load();
        fixture.state.save(new HeartbeatState(current.settings(), null, current.revision(), current.nextRun(),
                current.day(), 1, 0, new HeartbeatRun(fixture.clock.instant(), null, Outcome.RUNNING, 0, null, null),
                current.notices()));

        fixture.clock.advance(Duration.ofMinutes(20));
        var restored = fixture.service();
        restored.tick();
        assertEquals(Outcome.INTERRUPTED, restored.status().lastRun().outcome());
        assertEquals(Outcome.INTERRUPTED, fixture.state.load().lastRun().outcome());
        assertEquals(0, fixture.turnCalls.get());
        assertEquals(23, restored.status().remainingDailyRuns());
        fixture.minute(restored);
        assertEquals(1, fixture.turnCalls.get());
    }

    @Test
    void aRescheduledHeartbeatWakesOnlyAtTheNewTimeAndNeverAfterItIsDisabled() {
        var fixture = new Fixture();
        var heartbeat = fixture.service();
        Instant start = fixture.clock.instant();
        heartbeat.configure(new HeartbeatSettings(true, 20, "Inspect schedules.", null));
        assertEquals(start.plus(Duration.ofMinutes(20)), fixture.alarm.due);
        Runnable leftOver = fixture.alarm.beat;

        fixture.idleMinutes(5);
        heartbeat.configure(new HeartbeatSettings(true, 5, "Inspect schedules.", null));
        assertEquals(start.plus(Duration.ofMinutes(10)), fixture.alarm.due);
        fixture.idleMinutes(4);
        assertEquals(0, fixture.alarm.wakeUps);
        fixture.idleMinutes(1);
        assertEquals(1, fixture.alarm.wakeUps);
        assertEquals(1, fixture.turnCalls.get());
        assertEquals(start.plus(Duration.ofMinutes(15)), fixture.alarm.due);

        fixture.idleMinutes(2);
        heartbeat.configure(new HeartbeatSettings(false, 5, "Inspect schedules.", null));
        assertNull(fixture.alarm.due);
        fixture.idleMinutes(30);
        leftOver.run();
        assertEquals(1, fixture.alarm.wakeUps);
        assertEquals(1, fixture.turnCalls.get());
    }

    @Test
    void theFirstWakeUpIsArmedAtStartupFromTheStoredState() {
        var fixture = new Fixture();
        var heartbeat = fixture.service();
        heartbeat.start(new StartupEvent());
        assertEquals(heartbeat.status().nextRun(), fixture.alarm.due);
        fixture.idleMinutes(30);
        assertEquals(1, fixture.turnCalls.get());
        assertEquals(heartbeat.status().nextRun(), fixture.alarm.due);
    }

    @Test
    void aStateThatCannotBeSavedStopsTheWakeUpsUntilNewSettingsAreSaved() throws Exception {
        var fixture = new Fixture();
        var heartbeat = fixture.service();
        heartbeat.configure(new HeartbeatSettings(true, 1, "Inspect schedules.", null));
        Path file = directory.resolve("heartbeat.json");
        Files.delete(file);
        Files.createDirectories(file.resolve("blocker"));

        fixture.idleMinutes(5);
        assertEquals(1, fixture.alarm.wakeUps);
        assertEquals(0, fixture.turnCalls.get());
        assertNull(fixture.alarm.due);

        Files.delete(file.resolve("blocker"));
        Files.delete(file);
        heartbeat.configure(new HeartbeatSettings(true, 2, "Inspect schedules.", null));
        fixture.idleMinutes(2);
        assertEquals(1, fixture.turnCalls.get());
    }

    private final class Fixture {
        final MutableClock clock = new MutableClock();
        final TestChats chats = new TestChats();
        final TestDelivery delivery = new TestDelivery();
        final TestAlarm alarm = new TestAlarm();
        final SimpleMeterRegistry meters = new SimpleMeterRegistry();
        final HeartbeatStateFile state = new HeartbeatStateFile(directory.resolve("heartbeat.json"),
                JsonMapper.builder().build());
        final AtomicInteger turnCalls = new AtomicInteger();
        final List<String> prompts = new ArrayList<>();
        final List<TaskDestination> destinations = new ArrayList<>();
        final AtomicReference<Supplier<String>> reply = new AtomicReference<>(() -> "HEARTBEAT_OK");
        final AtomicReference<HeartbeatObservations> observed = new AtomicReference<>(new HeartbeatObservations(3, 2, true));
        final AtomicBoolean paused = new AtomicBoolean();
        int dailyRuns = 24;
        HeartbeatUnattended unattended = HeartbeatUnattended.MATRIX;
        Executor executor = Runnable::run;
        Runnable beforeTurn = () -> {
        };

        HeartbeatService service() {
            return new HeartbeatService(new TestConfig(dailyRuns, unattended), state, chats, () -> delivery, observed::get,
                    (prompt, destination) -> {
                        turnCalls.incrementAndGet();
                        prompts.add(prompt);
                        destinations.add(destination);
                        beforeTurn.run();
                        return reply.get().get();
                    }, clock, executor, new AgentMeters(meters), ignored -> {
                    }, ActivityLog.NOOP, alarm, paused::get);
        }

        void minute(HeartbeatService service) {
            clock.advance(Duration.ofMinutes(1));
            service.tick();
        }

        void idleMinutes(int minutes) {
            for (int minute = 0; minute < minutes; minute++) {
                clock.advance(Duration.ofMinutes(1));
                alarm.ring(clock.instant());
            }
        }
    }

    private static final class TestAlarm implements HeartbeatAlarm {
        Instant due;
        Runnable beat;
        int wakeUps;

        public void wakeAt(Instant due, Runnable beat) {
            this.due = due;
            this.beat = beat;
        }

        void ring(Instant now) {
            if (due != null && !due.isAfter(now)) {
                wakeUps++;
                beat.run();
            }
        }
    }

    private record TestConfig(int maximumDailyRuns, HeartbeatUnattended unattended) implements HeartbeatConfig {
        public int minimumIntervalMinutes() {
            return 1;
        }

        public int deadlineSeconds() {
            return 15;
        }

        public int ackMaxChars() {
            return 300;
        }

        public boolean enabled() {
            return true;
        }

        public int intervalMinutes() {
            return 30;
        }

        public Optional<String> prompt() {
            return Optional.empty();
        }

        public Optional<String> provider() {
            return Optional.empty();
        }
    }

    private static final class TestChats implements OwnerChatDirectory {
        private OwnerChat chat = new OwnerChat("discord", "fixture-owner-chat", Instant.EPOCH);

        public void remember(String provider, String chatId) {
            chat = new OwnerChat(provider, chatId, Instant.EPOCH);
        }

        public Optional<OwnerChat> lastChat(String provider) {
            return chat.providerId().equals(provider) ? Optional.of(chat) : Optional.empty();
        }

        public Optional<OwnerChat> mostRecent() {
            return Optional.of(chat);
        }
    }

    private static final class TestDelivery implements OwnerNoticeDelivery {
        final AtomicInteger sends = new AtomicInteger();
        TaskDestination target;
        MessageCard lastNotice;
        boolean fail;

        public boolean isAvailable(String provider) {
            return provider.equals("discord");
        }

        public void send(MessageOrigin origin, TaskDestination destination, MessageCard notice, Duration remaining) {
            target = destination;
            sends.incrementAndGet();
            lastNotice = notice;
            if (fail) {
                throw new IllegalStateException("sensitive error fixture");
            }
        }
    }

    private static final class MutableClock extends Clock {
        volatile Instant now = Instant.parse("2026-11-23T12:00:00Z");

        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        public Clock withZone(ZoneId zone) {
            return this;
        }

        public Instant instant() {
            return now;
        }

        void advance(Duration step) {
            now = now.plus(step);
        }
    }
}
