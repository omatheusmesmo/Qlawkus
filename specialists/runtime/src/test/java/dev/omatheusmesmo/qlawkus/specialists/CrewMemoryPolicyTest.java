package dev.omatheusmesmo.qlawkus.specialists;

import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.settings;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.cognition.MemorySlice;

class CrewMemoryPolicyTest {

    @TempDir
    Path state;

    private final CountDownLatch gate = new CountDownLatch(1);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private CrewService service;
    private String crewId;

    @AfterEach
    void release() {
        gate.countDown();
        CrewFixtures.await(() -> service.status(crewId).settled());
        executor.shutdownNow();
    }

    @Test
    void aWorkerSeesOnlyTheSlicesItsTaskShared() {
        CrewMemoryPolicy policy = start(List.of(new CrewTask("reader", "look"),
                new CrewTask("planner", "plan", null, null, null, null, false, List.of("facts"))));

        for (MemorySlice slice : MemorySlice.values()) {
            assertFalse(policy.allows(worker("reader"), slice), slice.word());
        }
        assertTrue(policy.allows(worker("planner"), MemorySlice.FACTS));
        assertFalse(policy.allows(worker("planner"), MemorySlice.PROFILE));
        assertFalse(policy.allows(worker("planner"), MemorySlice.TRANSCRIPTS));
    }

    @Test
    void theOwnersConversationsAreNeverNarrowedAndAnUnknownWorkerSeesNothing() {
        CrewMemoryPolicy policy = start(List.of(new CrewTask("reader", "look")));

        for (MemorySlice slice : MemorySlice.values()) {
            assertTrue(policy.allows("telegram:42", slice), slice.word());
            assertTrue(policy.allows(null, slice), slice.word());
            assertFalse(policy.allows("qlawkus-crew-ffffffffffffffff-ghost", slice), slice.word());
        }
    }

    private String worker(String name) {
        return "qlawkus-crew-" + crewId + "-" + name;
    }

    private CrewMemoryPolicy start(List<CrewTask> tasks) {
        service = new CrewService(settings(true, 4, 4, Duration.ofMinutes(1), 4000, 20),
                new CrewStore(state.resolve("crews")), (conversation, prompt, origin) -> {
                    try {
                        gate.await();
                    } catch (InterruptedException stop) {
                        throw new IllegalStateException(stop);
                    }
                    return "x";
                }, executor, notice -> {
                }, text -> text, Clock.systemUTC());
        crewId = service.start("t", tasks, new CrewOrigin("telegram:42", "telegram", "42")).id();
        return new CrewMemoryPolicy(service);
    }
}
