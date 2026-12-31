package dev.omatheusmesmo.qlawkus.ops;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;

import dev.omatheusmesmo.qlawkus.logging.Problems;
import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import io.quarkus.logging.Log;

/**
 * Runs the startup work nobody waits for. Quarkus opens the HTTP port only after every synchronous
 * {@code StartupEvent} observer has returned, so an observer that only logs or refreshes something hands its
 * work over here. Each work runs on its own virtual thread, with a request context as an observer has.
 *
 * <p>
 * {@link StartupWorkShutdownListener} ends what is still running when the application stops.
 */
@ApplicationScoped
public class StartupWork {

    private static final Duration INTERRUPT_INTERVAL = Duration.ofMillis(50);

    private final List<Thread> threads = new ArrayList<>();
    private volatile boolean stopping;

    /** Runs {@code work} in the background; a failure is logged and never stops the application. */
    public synchronized void start(String name, Runnable work) {
        threads.removeIf(thread -> !thread.isAlive());
        Thread thread = Thread.ofVirtual().name(name).unstarted(() -> run(name, work));
        threads.add(thread);
        thread.start();
    }

    /** Like {@link #start}, once all the work started before this call has ended. */
    public synchronized void startAfterOthers(String name, Runnable work) {
        List<Thread> others = List.copyOf(threads);
        start(name, () -> {
            if (ended(others) && !stopping) {
                work.run();
            }
        });
    }

    /** Whether the application is stopping, so a failure of interrupted work is not worth reporting. */
    public boolean stopping() {
        return stopping;
    }

    /**
     * Interrupts the work still running and waits for it, for {@code limit} at most. The interrupt is repeated
     * because a retried call takes the first one as a failed attempt and starts the next.
     */
    public void stop(Duration limit) {
        stopping = true;
        long deadline = System.nanoTime() + limit.toNanos();
        try {
            for (Thread thread : started()) {
                while (thread.isAlive() && System.nanoTime() < deadline) {
                    thread.interrupt();
                    thread.join(INTERRUPT_INTERVAL);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private synchronized List<Thread> started() {
        return List.copyOf(threads);
    }

    private void run(String name, Runnable work) {
        ManagedContext requests = Arc.container().requestContext();
        requests.activate();
        try {
            work.run();
        } catch (RuntimeException e) {
            if (!stopping) {
                Log.warnf(e, "Startup work '%s' failed: %s. The agent keeps running without it; fix the cause and "
                        + "restart to run it again.", name, Problems.describe(e));
            }
        } finally {
            requests.terminate();
        }
    }

    private static boolean ended(List<Thread> others) {
        try {
            for (Thread other : others) {
                other.join();
            }
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
