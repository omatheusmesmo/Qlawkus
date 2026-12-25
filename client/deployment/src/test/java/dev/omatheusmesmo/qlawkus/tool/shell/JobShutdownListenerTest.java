package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;

import io.quarkus.runtime.shutdown.ShutdownListener;

/**
 * The listener the platform calls on shutdown stops the running jobs and always acknowledges, so a failing job
 * never holds the shutdown sequence until its timeout.
 */
class JobShutdownListenerTest {

    @Test
    void stopsEveryJobWithTheShutdownReasonAndAcknowledges() {
        JobRegistry registry = mock(JobRegistry.class);
        ShutdownListener.ShutdownNotification notification = mock(ShutdownListener.ShutdownNotification.class);

        new JobShutdownListener().shutdown(notification, () -> registry);

        verify(registry).stopAll("shutdown");
        verify(notification).done();
    }

    @Test
    void aFailureWhileStoppingStillAcknowledges() {
        JobRegistry registry = mock(JobRegistry.class);
        doThrow(new IllegalStateException("boom")).when(registry).stopAll("shutdown");
        ShutdownListener.ShutdownNotification notification = mock(ShutdownListener.ShutdownNotification.class);

        new JobShutdownListener().shutdown(notification, () -> registry);

        verify(notification).done();
    }

    @Test
    void withoutARegistryItAcknowledgesAndDoesNothing() {
        ShutdownListener.ShutdownNotification notification = mock(ShutdownListener.ShutdownNotification.class);

        new JobShutdownListener().shutdown(notification, () -> null);

        verify(notification).done();
    }
}
