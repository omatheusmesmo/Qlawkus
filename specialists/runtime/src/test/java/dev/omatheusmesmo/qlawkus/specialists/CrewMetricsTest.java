package dev.omatheusmesmo.qlawkus.specialists;

import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.await;
import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.queueing;
import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.settings;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.jboss.logging.MDC;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.ModelScope;
import dev.omatheusmesmo.qlawkus.model.TokenUsageNormalizer;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class CrewMetricsTest {

    private static final CrewOrigin ORIGIN = new CrewOrigin("telegram:42", "telegram", "42");
    private static final String CREW_MDC = "crew";

    @TempDir
    Path state;

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledThreadPoolExecutor timers = new ScheduledThreadPoolExecutor(1);
    private final List<MessageCardReadyEvent> notices = new CopyOnWriteArrayList<>();
    private final List<Object> crewSeenByWorkers = new CopyOnWriteArrayList<>();
    private final CountDownLatch gate = new CountDownLatch(1);

    @AfterEach
    void release() {
        gate.countDown();
        executor.shutdownNow();
        timers.shutdownNow();
    }

    @Test
    void aCrewWhoseWorkersAllFinishIsCountedOnceAndIsActiveWhileItRuns() {
        CrewService service = service(2, Duration.ofMinutes(1), this::held);

        Crew started = service.start("research", tasks("a", "b"), ORIGIN);

        assertEquals(1.0, active());
        gate.countDown();
        await(() -> service.status(started.id()).settled());

        assertEquals(0.0, active());
        assertEquals(1.0, runs(AgentMeters.CREW_DONE));
        assertEquals(1.0, crewTimings(AgentMeters.CREW_DONE));
        assertEquals(2.0, workers(AgentMeters.WORKER_DONE));
        assertEquals(2.0, workerTimings(AgentMeters.WORKER_DONE));
        assertEquals(1.0, totalRuns());
        assertEquals(List.of(started.id(), started.id()), crewSeenByWorkers);
    }

    @Test
    void aTimedOutWorkerIsCountedAsTimeoutAndTheCrewAsPartialOnce() {
        CountDownLatch stubborn = new CountDownLatch(1);
        CountDownLatch entered = new CountDownLatch(1);
        CrewService service = service(2, Duration.ofSeconds(2), conversation -> {
            if (conversation.endsWith("-a")) {
                entered.countDown();
                awaitUninterruptibly(stubborn);
                return "late";
            }
            return "done";
        });

        Crew started = service.start("research", tasks("a", "b"), ORIGIN);
        await(() -> service.status(started.id()).settled());

        assertEquals(1.0, runs(AgentMeters.CREW_PARTIAL));
        assertEquals(1.0, workers(AgentMeters.WORKER_TIMEOUT));
        assertEquals(1.0, workers(AgentMeters.WORKER_DONE));
        assertEquals(1.0, workerTimings(AgentMeters.WORKER_TIMEOUT));

        stubborn.countDown();
        drainWorkers();
        assertEquals(1.0, totalRuns());
        assertEquals(1.0, workers(AgentMeters.WORKER_TIMEOUT));
        assertEquals(1.0, workers(AgentMeters.WORKER_DONE));
    }

    @Test
    void aCrewWithNoFinishedWorkerIsCountedAsFailed() {
        CrewService service = service(2, Duration.ofMinutes(1), conversation -> {
            throw new IllegalStateException("provider said something private");
        });

        Crew started = service.start("research", tasks("a"), ORIGIN);
        await(() -> service.status(started.id()).settled());

        assertEquals(1.0, runs(AgentMeters.CREW_FAILED));
        assertEquals(1.0, workers(AgentMeters.WORKER_FAILED));
        assertEquals(1.0, totalRuns());
    }

    @Test
    void aCancelledCrewIsCountedOnceEvenWhenAStubbornWorkerReturnsLater() {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch stubborn = new CountDownLatch(1);
        CrewService service = service(1, Duration.ofMinutes(1), conversation -> {
            entered.countDown();
            awaitUninterruptibly(stubborn);
            return "late";
        });
        Crew started = service.start("research", tasks("a", "b"), ORIGIN);
        await(() -> entered.getCount() == 0);

        service.cancel(started.id());

        assertEquals(0.0, active());
        assertEquals(1.0, runs(AgentMeters.CREW_CANCELLED));
        assertEquals(1.0, crewTimings(AgentMeters.CREW_CANCELLED));
        assertEquals(2.0, workers(AgentMeters.WORKER_CANCELLED));
        assertEquals(1.0, workerTimings(AgentMeters.WORKER_CANCELLED));

        stubborn.countDown();
        drainWorkers();
        assertEquals(1.0, totalRuns());
        assertEquals(1.0, crewTimings(AgentMeters.CREW_CANCELLED));
        assertEquals(2.0, workers(AgentMeters.WORKER_CANCELLED));
        assertEquals(0.0, workers(AgentMeters.WORKER_DONE));
    }

    @Test
    void aCrewLeftUnfinishedByAShutdownIsClosedAsAbandonedOnceAtTheRestart() {
        CountDownLatch entered = new CountDownLatch(1);
        CrewService before = service(1, Duration.ofMinutes(1), conversation -> {
            entered.countDown();
            return held(conversation);
        });
        before.start("research", tasks("a", "b"), ORIGIN);
        await(() -> entered.getCount() == 0);

        before.stop();
        drainWorkers();
        assertEquals(0.0, totalRuns(), "a shutdown records nothing, the restart does");

        CrewService after = new CrewService(settings(true, 4, 1, Duration.ofMinutes(1), 4000, 20), store(),
                (conversation, prompt, origin) -> {
                    throw new AssertionError("a restart must not resume a worker");
                }, executor, notices::add, text -> text, Clock.systemUTC(), 0, timers, meters());
        after.recover();
        after.recover();

        assertEquals(1.0, runs(AgentMeters.CREW_ABANDONED));
        assertEquals(1.0, totalRuns());
        assertEquals(2.0, workers(AgentMeters.WORKER_CANCELLED));
        assertEquals(1.0, workerTimings(AgentMeters.WORKER_CANCELLED));
    }

    @Test
    void crewsWaitingForASlotAreTheQueuedGaugeAndNeverTheActiveOne() {
        CrewService service = new CrewService(queueing(4, 2, 1, 3, false), store(),
                (conversation, prompt, origin) -> held(conversation), executor, notices::add, text -> text,
                Clock.systemUTC(), 0, timers, meters());

        service.start("first", tasks("a"), ORIGIN);
        Crew second = service.start("second", tasks("b"), ORIGIN);
        service.start("third", tasks("c"), ORIGIN);

        assertEquals(1.0, active());
        assertEquals(2.0, queued());
        service.cancel(second.id());
        assertEquals(1.0, queued());
        assertEquals(1.0, runs(AgentMeters.CREW_CANCELLED));
        gate.countDown();
        await(() -> queued() == 0.0 && active() == 0.0);
    }

    @Test
    void aWorkerARestartFoundRunningIsCountedAsInterruptedAndTheCrewAsAbandoned() {
        CountDownLatch entered = new CountDownLatch(1);
        CrewService before = new CrewService(queueing(4, 1, 1, 3, true), store(),
                (conversation, prompt, origin) -> {
                    entered.countDown();
                    return held(conversation);
                }, executor, notices::add, text -> text, Clock.systemUTC(), 0, timers, meters());
        before.start("research", tasks("a"), ORIGIN);
        await(() -> entered.getCount() == 0);
        before.stop();
        drainWorkers();

        new CrewService(queueing(4, 1, 1, 3, true), store(), (conversation, prompt, origin) -> {
            throw new AssertionError("an interrupted worker must not run again");
        }, Executors.newVirtualThreadPerTaskExecutor(), notices::add, text -> text, Clock.systemUTC(), 0, timers,
                meters()).recover();

        assertEquals(1.0, workers(AgentMeters.WORKER_INTERRUPTED));
        assertEquals(1.0, workerTimings(AgentMeters.WORKER_INTERRUPTED));
        assertEquals(1.0, runs(AgentMeters.CREW_ABANDONED));
        assertEquals(1.0, totalRuns());
    }

    @Test
    void stopLeavesNoCrewActiveInThisProcess() {
        CrewService service = service(2, Duration.ofMinutes(1), this::held);
        service.start("research", tasks("a"), ORIGIN);
        assertEquals(1.0, active());

        service.stop();

        assertEquals(0.0, active());
    }

    @Test
    void workerTokensAreMeteredByDeltaWithCrewFreeTags() {
        CrewService service = service(2, Duration.ofMinutes(1), conversation -> {
            if (conversation.endsWith("-a")) {
                ModelScope.reportTokens(responseWithTokens(120), TokenUsageNormalizer.defaults());
                ModelScope.reportTokens(responseWithTokens(80), TokenUsageNormalizer.defaults());
            } else {
                ModelScope.reportTokens(responseWithTokens(150), TokenUsageNormalizer.defaults());
            }
            return "done";
        });

        Crew started = service.start("research", tasks("a", "b"), ORIGIN);
        await(() -> service.status(started.id()).settled());

        Counter counter = registry.find(AgentMeters.CREW_WORKER_TOKENS).counter();
        assertEquals(350.0, counter.count());
        assertEquals(0, counter.getId().getTags().size());
    }

    private static ChatResponse responseWithTokens(int total) {
        return ChatResponse.builder()
                .aiMessage(AiMessage.from("ok"))
                .tokenUsage(new TokenUsage(total / 2, total - (total / 2), total))
                .build();
    }

    private CrewService service(int concurrency, Duration timeout, Function<String, String> worker) {
        timers.setRemoveOnCancelPolicy(true);
        return new CrewService(settings(true, 4, concurrency, timeout, 4000, 20), store(),
                (conversation, prompt, origin) -> worker.apply(conversation), executor, notices::add,
                text -> text, Clock.systemUTC(), 0, timers, meters());
    }

    private AgentMeters meters() {
        return new AgentMeters(registry);
    }

    private CrewStore store() {
        return new CrewStore(state.resolve("crews"));
    }

    private String held(String conversation) {
        crewSeenByWorkers.add(String.valueOf(MDC.get(CREW_MDC)));
        try {
            gate.await();
            return "done";
        } catch (InterruptedException stop) {
            throw new IllegalStateException(stop);
        }
    }

    private double active() {
        var gauge = registry.find(AgentMeters.CREW_ACTIVE).gauge();
        return gauge == null ? 0.0 : gauge.value();
    }

    private double queued() {
        var gauge = registry.find(AgentMeters.CREW_QUEUED).gauge();
        return gauge == null ? 0.0 : gauge.value();
    }

    private double runs(String outcome) {
        return counter(AgentMeters.CREW_RUNS, outcome);
    }

    private double workers(String outcome) {
        return counter(AgentMeters.CREW_WORKERS, outcome);
    }

    private double counter(String name, String outcome) {
        Counter counter = registry.find(name).tag("outcome", outcome).counter();
        return counter == null ? 0.0 : counter.count();
    }

    private double totalRuns() {
        return registry.find(AgentMeters.CREW_RUNS).counters().stream().mapToDouble(Counter::count).sum();
    }

    private double crewTimings(String outcome) {
        var timer = registry.find(AgentMeters.CREW_DURATION).tag("outcome", outcome).timer();
        return timer == null ? 0.0 : timer.count();
    }

    private double workerTimings(String outcome) {
        var timer = registry.find(AgentMeters.CREW_WORKER_DURATION).tag("outcome", outcome).timer();
        return timer == null ? 0.0 : timer.count();
    }

    private void drainWorkers() {
        executor.shutdown();
        try {
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        } catch (InterruptedException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (latch.getCount() > 0 && System.nanoTime() < deadline) {
            try {
                latch.await(100, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {
                Thread.interrupted();
            }
        }
    }

    private static List<CrewTask> tasks(String... names) {
        return List.of(names).stream().map(name -> new CrewTask(name, "brief for " + name)).toList();
    }
}
