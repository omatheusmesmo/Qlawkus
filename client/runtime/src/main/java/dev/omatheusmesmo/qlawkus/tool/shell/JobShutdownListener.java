package dev.omatheusmesmo.qlawkus.tool.shell;

import java.util.function.Supplier;

import io.quarkus.arc.Arc;
import io.quarkus.logging.Log;
import io.quarkus.runtime.shutdown.ShutdownListener;

/**
 * Stops every running background job when the application stops, so a rollout does not leave a build running
 * with nobody to read it. A job does not survive a restart, and its record says it was stopped on shutdown.
 *
 * <p>
 * Like {@link PtyShutdownListener} it is registered as a build item, so the instance is created during
 * augmentation, before any container exists: it holds no field and resolves {@link JobRegistry} from Arc when it
 * runs. It always acknowledges, so one failing job cannot hold the shutdown sequence until its timeout.
 */
public class JobShutdownListener implements ShutdownListener {

    static final String REASON = "shutdown";

    @Override
    public void shutdown(ShutdownNotification notification) {
        shutdown(notification, JobShutdownListener::registryFromArc);
    }

    void shutdown(ShutdownNotification notification, Supplier<JobRegistry> registry) {
        try {
            JobRegistry jobs = registry.get();
            if (jobs != null) {
                jobs.stopAll(REASON);
            }
        } catch (RuntimeException e) {
            Log.warnf(e, "Jobs: stopping them on shutdown failed");
        } finally {
            notification.done();
        }
    }

    private static JobRegistry registryFromArc() {
        if (!Arc.container().isRunning()) {
            return null;
        }
        return Arc.container().instance(JobRegistry.class).get();
    }
}
