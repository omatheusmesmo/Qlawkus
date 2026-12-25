package dev.omatheusmesmo.qlawkus.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import jakarta.enterprise.inject.Instance;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.quarkus.runtime.StartupEvent;
import io.quarkus.test.junit.QuarkusTest;

/** The port opens once every startup observer returned, so a slow subsystem must not hold the report's observer. */
@QuarkusTest
class StartupReportInBackgroundTest {

    private final List<String> logged = new CopyOnWriteArrayList<>();
    private final Logger logger = Logger.getLogger(StartupReport.class.getName());
    private final Handler handler = new Handler() {
        @Override
        public void publish(LogRecord record) {
            logged.add(record.getMessage());
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    @BeforeEach
    void capture() {
        logger.addHandler(handler);
    }

    @AfterEach
    void release() {
        logger.removeHandler(handler);
    }

    @Test
    void aSlowContributorDoesNotHoldTheStartAndTheReportIsStillLogged() {
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean gaveUp = new AtomicBoolean();
        DiagnosticsContributor slow = () -> {
            gaveUp.set(!awaitQuietly(release));
            return List.of(new DiagnosticLine("slow", "planted=yes", DiagnosticLine.Severity.DEGRADED, "Fix it."));
        };
        reportOf(slow).onStart(new StartupEvent());

        assertFalse(gaveUp.get(), "the start waited for the contributor");
        assertEquals(List.of(), logged);

        release.countDown();
        Awaitility.await().until(() -> logged.size() == 2);
        assertEquals(List.of("Qlawkus ready\n  slow             planted=yes", "slow: planted=yes. Fix it."), logged);
    }

    private static boolean awaitQuietly(CountDownLatch latch) {
        try {
            return latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static StartupReport reportOf(DiagnosticsContributor contributor) {
        Instance<DiagnosticsContributor> instance = mock(Instance.class);
        when(instance.iterator()).thenAnswer(ignored -> List.of(contributor).iterator());
        return new StartupReport(instance, new StartupWork());
    }
}
