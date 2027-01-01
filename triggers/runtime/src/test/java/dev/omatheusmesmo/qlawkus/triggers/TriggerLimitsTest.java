package dev.omatheusmesmo.qlawkus.triggers;

import static dev.omatheusmesmo.qlawkus.triggers.TriggerDecision.ACCEPTED;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerDecision.RATE_LIMITED;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerDecision.TOO_LARGE;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerFixture.NAME;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerFixture.NOW;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerFixture.SECRET;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.autonomy.AutonomyGate;

class TriggerLimitsTest {

    private static final byte[] BODY = "{}".getBytes(StandardCharsets.UTF_8);

    @Test
    void aBodyLargerThanTheLimitIsRefused() {
        TriggerIngress ingress = TriggerFixture.ingress(TriggerFixture.trigger(SECRET, 600, 6), AutonomyGate.OPEN,
                turn -> {
                });

        assertEquals(TOO_LARGE, accept(ingress, "x".repeat(601).getBytes(StandardCharsets.UTF_8)).decision());
    }

    @Test
    void aBodyAtTheLimitIsAccepted() {
        TriggerIngress ingress = TriggerFixture.ingress(TriggerFixture.trigger(SECRET, 600, 6), AutonomyGate.OPEN,
                turn -> {
                });

        assertEquals(ACCEPTED, accept(ingress, "x".repeat(600).getBytes(StandardCharsets.UTF_8)).decision());
    }

    @Test
    void requestsPastThePerMinuteLimitAreRefusedUntilTheWindowHasPassed() {
        AtomicReference<Instant> now = new AtomicReference<>(NOW);
        TriggerIngress ingress = new TriggerIngress(TriggerFixture.config(TriggerFixture.trigger(SECRET, 16384, 2)),
                AutonomyGate.OPEN, new TriggerFixture.Owners("telegram", Set.of("telegram")), turn -> {
                }, clockAt(now), Runnable::run);

        assertEquals(ACCEPTED, accept(ingress, BODY).decision());
        assertEquals(ACCEPTED, accept(ingress, BODY).decision());
        assertEquals(RATE_LIMITED, accept(ingress, BODY).decision());

        now.set(NOW.plusSeconds(61));

        assertEquals(ACCEPTED, accept(ingress, BODY).decision());
    }

    @Test
    void aSecondRunWhileOneIsInFlightIsRefusedAndTheTriggerIsFreeAgainWhenItEnds() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            TriggerIngress ingress = new TriggerIngress(TriggerFixture.config(TriggerFixture.trigger(SECRET, 16384, 6)),
                    AutonomyGate.OPEN, new TriggerFixture.Owners("telegram", Set.of("telegram")), turn -> {
                        runs.incrementAndGet();
                        started.countDown();
                        try {
                            release.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        }
                    }, Clock.fixed(NOW, ZoneOffset.UTC), pool);

            assertEquals(ACCEPTED, accept(ingress, BODY).decision());
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertEquals(RATE_LIMITED, accept(ingress, BODY).decision());

            release.countDown();
            await(pool);
            assertEquals(1, runs.get());

            assertEquals(ACCEPTED, accept(ingress, BODY).decision());
            await(pool);
            assertEquals(2, runs.get());
        } finally {
            pool.shutdownNow();
        }
    }

    private static TriggerResult accept(TriggerIngress ingress, byte[] body) {
        return ingress.accept(NAME, "Bearer " + SECRET, null, body);
    }

    /** Waits for the turns the pool has already been given, so the one in flight has ended. */
    private static void await(ExecutorService pool) throws Exception {
        pool.submit(() -> null).get(5, TimeUnit.SECONDS);
    }

    private static Clock clockAt(AtomicReference<Instant> now) {
        return new Clock() {

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
    }
}
