package dev.omatheusmesmo.qlawkus.specialists;

import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.await;
import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.queueing;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyChanged;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;

class CrewPauseTest {

    private static final CrewOrigin ORIGIN = new CrewOrigin("telegram:42", "telegram", "42");

    @TempDir
    Path state;

    private final AtomicBoolean paused = new AtomicBoolean();
    private final CountDownLatch hold = new CountDownLatch(1);
    private final Set<String> ran = ConcurrentHashMap.newKeySet();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void release() throws InterruptedException {
        hold.countDown();
        executor.shutdownNow();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS), "a worker outlived its test");
    }

    @Test
    void noCrewStartsAndNoWorkerIsRetriedWhilePaused() {
        CrewService crews = service();
        paused.set(true);

        SpecialistProblem refused = assertThrows(SpecialistProblem.class,
                () -> crews.start("research", tasks("a"), ORIGIN));

        assertEquals(409, refused.status());
        assertTrue(refused.getMessage().contains("paused autonomous work"), refused.getMessage());
        assertEquals(List.of(), crews.list());
        assertEquals(409, assertThrows(SpecialistProblem.class,
                () -> crews.retryWorker("0123456789abcdef", "a", null)).status());
    }

    @Test
    void theWorkerThatRunsFinishesAndTheRestWaitsForTheResume() {
        CrewService crews = service();
        String id = crews.start("research", tasks("a", "b"), ORIGIN).id();
        String queued = crews.start("more", tasks("c"), ORIGIN).id();
        await(() -> ran.contains("a"));

        pause(crews, true);
        hold.countDown();
        await(() -> stateOf(crews, id, 0) == WorkerState.DONE);

        assertEquals(WorkerState.QUEUED, stateOf(crews, id, 1));
        assertEquals(WorkerState.QUEUED, stateOf(crews, queued, 0));
        assertEquals(Set.of("a"), ran);

        pause(crews, false);
        await(() -> crews.status(id).settled() && crews.status(queued).settled());
        assertEquals(Set.of("a", "b", "c"), ran);
    }

    @Test
    void aRestartDuringThePauseHoldsTheUnfinishedCrew() {
        hold.countDown();
        CrewService before = service();
        before.stop();
        String id = before.start("research", tasks("a"), ORIGIN).id();
        paused.set(true);
        CrewService after = service();

        after.recover();

        assertEquals(WorkerState.QUEUED, stateOf(after, id, 0));
        assertEquals(1, after.queuedCrews());
        assertEquals(Set.of(), ran);

        pause(after, false);
        await(() -> after.status(id).settled());
        assertEquals(WorkerState.DONE, stateOf(after, id, 0));
    }

    private void pause(CrewService crews, boolean on) {
        paused.set(on);
        crews.onAutonomyChanged(new AutonomyChanged(on));
    }

    private CrewService service() {
        return new CrewService(queueing(4, 1, 1, 3, true), new CrewStore(state.resolve("crews")), null,
                (conversation, prompt, origin) -> work(conversation), prompt -> "summary", executor, notice -> {
                }, live -> {
                }, reply -> {
                }, prompt -> {
                }, settled -> {
                }, text -> text, Clock.systemUTC(), 0, new ScheduledThreadPoolExecutor(1), AgentMeters.disabled(),
                List.of(SpecialistsConfig.Tier.DEFAULT), CrewTracing.disabled(), null, ActivityLog.NOOP, paused::get, null);
    }

    private String work(String conversation) {
        ran.add(conversation.substring(conversation.lastIndexOf('-') + 1));
        try {
            hold.await();
            return "done";
        } catch (InterruptedException stop) {
            throw new IllegalStateException(stop);
        }
    }

    private static WorkerState stateOf(CrewService crews, String id, int worker) {
        return crews.status(id).workers().get(worker).state();
    }

    private static List<CrewTask> tasks(String... names) {
        return List.of(names).stream().map(name -> new CrewTask(name, "brief for " + name)).toList();
    }
}
