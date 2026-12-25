package dev.omatheusmesmo.qlawkus.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

import io.quarkus.arc.Arc;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class StartupWorkTest {

    private final StartupWork startupWork = new StartupWork();

    @Test
    void theLastWorkWaitsForTheOthersAlsoWhenOneOfThemFails() {
        CountDownLatch release = new CountDownLatch(1);
        List<String> done = new CopyOnWriteArrayList<>();
        startupWork.start("slow", () -> {
            awaitUninterrupted(release);
            done.add("slow");
        });
        startupWork.start("failing", () -> {
            throw new IllegalStateException("planted");
        });

        startupWork.startAfterOthers("last", () -> done.add("last"));

        assertEquals(List.of(), done);
        release.countDown();
        Awaitility.await().until(() -> done.size() == 2);
        assertEquals(List.of("slow", "last"), done);
    }

    @Test
    void theWorkRunsWithARequestContextOfItsOwn() {
        AtomicBoolean active = new AtomicBoolean();

        startupWork.start("context", () -> active.set(Arc.container().requestContext().isActive()));

        Awaitility.await().untilTrue(active);
    }

    @Test
    void aStopEndsWorkThatTakesTheFirstInterruptAsAFailedAttemptAndSkipsTheWorkWaitingForIt() {
        CountDownLatch never = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        AtomicBoolean ended = new AtomicBoolean();
        AtomicBoolean ranAfterwards = new AtomicBoolean();
        startupWork.start("retrying", () -> {
            started.countDown();
            for (int attempt = 0; attempt < 3; attempt++) {
                interruptedWaitingFor(never);
            }
            ended.set(true);
        });
        startupWork.startAfterOthers("last", () -> ranAfterwards.set(true));
        awaitUninterrupted(started);

        startupWork.stop(Duration.ofSeconds(10));

        assertTrue(startupWork.stopping());
        assertTrue(ended.get(), "the stop returned while the work was still running");
        assertFalse(ranAfterwards.get(), "work started after the stop");
    }

    private static void awaitUninterrupted(CountDownLatch latch) {
        assertFalse(interruptedWaitingFor(latch));
    }

    private static boolean interruptedWaitingFor(CountDownLatch latch) {
        try {
            latch.await();
            return false;
        } catch (InterruptedException e) {
            return true;
        }
    }
}
