package dev.omatheusmesmo.qlawkus.store.pg.reconcile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.config.CognitionConfig;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.pg.CognitionBackendState;
import io.quarkus.runtime.StartupEvent;

/**
 * Pins that the boot-time reconcile never holds up startup: it embeds every file-only fact through the
 * provider, so an unreachable or throttled provider would otherwise keep the app from listening for as
 * long as the retries last.
 */
class HybridReconcileStartupTest {

    @Test
    void disabledStartupSkipsTheBackgroundReconcile() {
        CognitionBackendState backend = mock(CognitionBackendState.class);
        when(backend.isHybrid()).thenReturn(true);
        CognitionReconciler reconciler = mock(CognitionReconciler.class);
        AgentMeters meters = mock(AgentMeters.class);
        var startup = new HybridReconcileStartup(reconciler, backend, meters, mock(CognitionConfig.class));

        startup.onStart(mock(StartupEvent.class));

        verifyNoInteractions(meters, reconciler);
    }

    @Test
    void onStartReturnsWhileTheReconcileRunsInTheBackgroundOnTheBatchWorkload() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<String> workload = new AtomicReference<>();
        CognitionReconciler reconciler = mock(CognitionReconciler.class);
        when(reconciler.reconcileAll()).thenAnswer(invocation -> {
            workload.set(WorkloadContext.current());
            started.countDown();
            release.await(10, TimeUnit.SECONDS);
            finished.countDown();
            return null;
        });
        CognitionBackendState backend = mock(CognitionBackendState.class);
        when(backend.isHybrid()).thenReturn(true);
        CognitionConfig config = mock(CognitionConfig.class);
        when(config.reconcileAtStart()).thenReturn(true);
        HybridReconcileStartup startup = new HybridReconcileStartup(reconciler, backend, AgentMeters.disabled(), config);

        startup.onStart(mock(StartupEvent.class));

        assertTrue(started.await(5, TimeUnit.SECONDS), "the reconcile should have started");
        assertEquals(1, finished.getCount(), "onStart must return before the reconcile finishes");
        assertEquals(WorkloadContext.BATCH, workload.get());
        release.countDown();
        assertTrue(finished.await(5, TimeUnit.SECONDS));
    }
}
