package dev.omatheusmesmo.qlawkus.ops;

import java.time.Duration;

import io.quarkus.arc.Arc;
import io.quarkus.logging.Log;
import io.quarkus.runtime.shutdown.ShutdownListener;

/**
 * Ends the {@link StartupWork} still running when the application stops, before the beans and connections it
 * uses are closed under it. Registered as a build item, so the instance is created during augmentation: it
 * holds no field and resolves the bean from Arc when it runs.
 */
public class StartupWorkShutdownListener implements ShutdownListener {

    private static final Duration LIMIT = Duration.ofSeconds(2);

    @Override
    public void shutdown(ShutdownNotification notification) {
        try {
            if (Arc.container().isRunning()) {
                Arc.container().instance(StartupWork.class).get().stop(LIMIT);
            }
        } catch (RuntimeException e) {
            Log.warnf(e, "Startup work: stopping it on shutdown failed");
        } finally {
            notification.done();
        }
    }
}
