package dev.omatheusmesmo.qlawkus.agent.ledger;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.store.DurableTaskStateStore;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;

class TaskLedgersRestoreLockTest {

    @Test
    void aSlowRestoreOfOneConversationDoesNotBlockAnotherConversation() throws Exception {
        CountDownLatch restoreStarted = new CountDownLatch(1);
        CountDownLatch releaseRestore = new CountDownLatch(1);
        DurableTaskStateStore slowStore = new DurableTaskStateStore() {
            @Override
            public Optional<DurableTaskState> find(String sessionId) {
                if (sessionId.equals("slow")) {
                    restoreStarted.countDown();
                    try {
                        releaseRestore.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return Optional.empty();
            }

            @Override
            public void save(String sessionId, DurableTaskState state) {
            }

            @Override
            public void forget(String sessionId) {
            }

            @Override
            public void verifyWritable() {
            }
        };
        TaskLedgers ledgers = new TaskLedgers(TaskLedgers.Settings.defaults(), TestRedactors.withNoConfiguredSecrets(),
                slowStore);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> slow = pool.submit(() -> ledgers.snapshot("slow"));
            assertTrue(restoreStarted.await(5, TimeUnit.SECONDS));

            Future<Optional<TaskLedger.Snapshot>> other = pool.submit(() -> ledgers.snapshot("fast"));

            assertTrue(other.get(5, TimeUnit.SECONDS).isEmpty());
            releaseRestore.countDown();
            slow.get(5, TimeUnit.SECONDS);
        } finally {
            releaseRestore.countDown();
            pool.shutdownNow();
        }
    }
}
