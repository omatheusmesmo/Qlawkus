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
        var startup = new HybridReconcileStartup();
        startup.config = mock(CognitionConfig.class);
        startup.backend = mock(CognitionBackendState.class);
        when(startup.backend.isHybrid()).thenReturn(true);
        startup.reconciler = mock(CognitionReconciler.class);
        startup.meters = mock(AgentMeters.class);

        startup.onStart(mock(StartupEvent.class));

        verifyNoInteractions(startup.meters, startup.reconciler);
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
        HybridReconcileStartup startup = new HybridReconcileStartup();
        startup.reconciler = reconciler;
        startup.backend = backend;
        startup.meters = new AgentMeters();
        startup.config = mock(CognitionConfig.class);
        when(startup.config.reconcileAtStart()).thenReturn(true);

        startup.onStart(mock(StartupEvent.class));

        assertTrue(started.await(5, TimeUnit.SECONDS), "the reconcile should have started");
        assertEquals(1, finished.getCount(), "onStart must return before the reconcile finishes");
        assertEquals(WorkloadContext.BATCH, workload.get());
        release.countDown();
        assertTrue(finished.await(5, TimeUnit.SECONDS));
    }
}
