package dev.omatheusmesmo.qlawkus.specialists;

import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.await;
import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.queueing;
import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.settings;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;

/**
 * Pins the trace a crew leaves: one root span for the crew, linked to the span that started it, one child
 * span per worker, and whatever the worker's turn opens nested under its own worker span, which is what turns
 * N unrelated turns into one crew in a trace viewer.
 */
class CrewTracingTest {

    private static final String TITLE = "quarterly-owner-title";
    private static final String BRIEF = "read the confidential owner brief";
    private static final CrewOrigin ORIGIN = new CrewOrigin("telegram:42", "telegram", "42");

    @TempDir
    Path state;

    private final InMemorySpanExporter exporter = InMemorySpanExporter.create();
    private final SdkTracerProvider provider = SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build();
    private final Tracer tracer = provider.get("test");
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledThreadPoolExecutor timers = new ScheduledThreadPoolExecutor(1);
    private final List<MessageCardReadyEvent> notices = new CopyOnWriteArrayList<>();
    private final List<SpanContext> seenByWorkers = new CopyOnWriteArrayList<>();
    private final CountDownLatch gate = new CountDownLatch(1);

    @AfterEach
    void close() {
        gate.countDown();
        executor.shutdownNow();
        timers.shutdownNow();
        provider.close();
    }

    @Test
    void aCrewIsOneTraceWithAChildSpanPerWorkerLinkedToTheSpanThatStartedIt() {
        CrewService service = service(2, Duration.ofMinutes(1), conversation -> {
            seenByWorkers.add(Span.current().getSpanContext());
            Span tool = tracer.spanBuilder("langchain4j.tools.readFile").startSpan();
            tool.end();
            return "done";
        });
        Span turn = tracer.spanBuilder("chat turn").startSpan();
        Crew started;
        try (Scope ignored = turn.makeCurrent()) {
            started = service.start(TITLE, tasks("a", "b"), ORIGIN);
        } finally {
            turn.end();
        }
        await(() -> service.status(started.id()).settled());

        SpanData crew = only("qlawkus.crew");
        assertFalse(crew.getParentSpanContext().isValid(), "a crew outlives the request, so it is a new root");
        assertNotEquals(turn.getSpanContext().getTraceId(), crew.getTraceId());
        assertEquals(1, crew.getLinks().size());
        assertEquals(turn.getSpanContext().getTraceId(), crew.getLinks().get(0).getSpanContext().getTraceId());
        assertEquals(turn.getSpanContext().getSpanId(), crew.getLinks().get(0).getSpanContext().getSpanId());
        assertEquals("invoke_agent", text(crew, "gen_ai.operation.name"));
        assertEquals("crew", text(crew, "gen_ai.agent.name"));
        assertEquals(started.id(), text(crew, "qlawkus.crew.id"));
        assertEquals(2L, crew.getAttributes().get(AttributeKey.longKey("qlawkus.crew.workers")));
        assertEquals("done", text(crew, "qlawkus.crew.outcome"));
        assertEquals(StatusCode.UNSET, crew.getStatus().getStatusCode());

        List<SpanData> workers = spans("qlawkus.crew.worker");
        assertEquals(2, workers.size());
        for (SpanData worker : workers) {
            assertEquals(crew.getTraceId(), worker.getTraceId());
            assertEquals(crew.getSpanId(), worker.getParentSpanId());
            assertEquals("invoke_agent", text(worker, "gen_ai.operation.name"));
            assertEquals(started.id(), text(worker, "qlawkus.crew.id"));
            assertEquals("done", text(worker, "qlawkus.crew.worker.outcome"));
            assertEquals(text(worker, "gen_ai.agent.name"),
                    String.valueOf(worker.getAttributes().get(AttributeKey.longKey("qlawkus.crew.worker"))));
        }
        assertEquals(List.of("0", "1"), workers.stream().map(worker -> text(worker, "gen_ai.agent.name"))
                .sorted().toList());

        List<SpanData> tools = spans("langchain4j.tools.readFile");
        assertEquals(2, tools.size());
        for (SpanData tool : tools) {
            assertEquals(crew.getTraceId(), tool.getTraceId(),
                    "what a worker's turn opens must land in the crew's trace");
            assertTrue(workers.stream().anyMatch(worker -> worker.getSpanId().equals(tool.getParentSpanId())),
                    "a tool span nests under the worker that made the call");
        }
        assertEquals(2, seenByWorkers.stream().map(SpanContext::getTraceId).filter(crew.getTraceId()::equals)
                .count());
    }

    @Test
    void aWorkerThatTimesOutEndsItsSpanWithAnErrorAndTheCrewIsPartial() {
        CountDownLatch stubborn = new CountDownLatch(1);
        CrewService service = service(2, Duration.ofMillis(100), conversation -> {
            if (conversation.endsWith("-a")) {
                awaitUninterruptibly(stubborn);
                return "late";
            }
            return "done";
        });

        Crew started = service.start(TITLE, tasks("a", "b"), ORIGIN);
        await(() -> service.status(started.id()).settled());

        SpanData slow = workerSpan("0");
        assertEquals(StatusCode.ERROR, slow.getStatus().getStatusCode());
        assertEquals("timeout", text(slow, "qlawkus.crew.worker.outcome"));
        assertEquals("done", text(workerSpan("1"), "qlawkus.crew.worker.outcome"));
        assertEquals("partial", text(only("qlawkus.crew"), "qlawkus.crew.outcome"));

        stubborn.countDown();
        executor.shutdown();
        awaitTermination();
        assertEquals(3, exporter.getFinishedSpanItems().size(), "a late return must not end a span twice");
    }

    @Test
    void aWorkerWhoseTurnFailsEndsItsSpanWithAnErrorAndTheCrewFailed() {
        CrewService service = service(1, Duration.ofMinutes(1), conversation -> {
            throw new IllegalStateException(BRIEF);
        });

        Crew started = service.start(TITLE, tasks("a"), ORIGIN);
        await(() -> service.status(started.id()).settled());

        SpanData worker = workerSpan("0");
        assertEquals(StatusCode.ERROR, worker.getStatus().getStatusCode());
        assertEquals("failed", text(worker, "qlawkus.crew.worker.outcome"));
        SpanData crew = only("qlawkus.crew");
        assertEquals("failed", text(crew, "qlawkus.crew.outcome"));
        assertEquals(StatusCode.ERROR, crew.getStatus().getStatusCode());
    }

    @Test
    void cancellingEndsEveryWorkerSpanIncludingTheOnesThatNeverRanAndTheCrewOnce() {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch stubborn = new CountDownLatch(1);
        CrewService service = service(1, Duration.ofMinutes(1), conversation -> {
            entered.countDown();
            awaitUninterruptibly(stubborn);
            return "late";
        });
        Crew started = service.start(TITLE, tasks("a", "b"), ORIGIN);
        await(() -> entered.getCount() == 0);

        service.cancel(started.id());

        SpanData crew = only("qlawkus.crew");
        assertEquals("cancelled", text(crew, "qlawkus.crew.outcome"));
        assertTrue(eventNames(crew).contains("cancelled"));
        assertEquals("cancelled", text(workerSpan("0"), "qlawkus.crew.worker.outcome"));
        assertEquals("cancelled", text(workerSpan("1"), "qlawkus.crew.worker.outcome"));

        stubborn.countDown();
        executor.shutdown();
        awaitTermination();
        assertEquals(3, exporter.getFinishedSpanItems().size(),
                "a worker returning after the cancel must not add or end a span");
    }

    @Test
    void workersAreQueuedBeforeTheyStartAndTheOrderIsOnTheirSpans() {
        CrewService service = service(1, Duration.ofMinutes(1), conversation -> "done");

        Crew started = service.start(TITLE, tasks("a", "b"), ORIGIN);
        await(() -> service.status(started.id()).settled());

        SpanData second = workerSpan("1");
        assertEquals(List.of("queued", "started", "done"), eventNames(second));
        SpanData crew = only("qlawkus.crew");
        assertEquals(2, eventNames(crew).stream().filter("worker.queued"::equals).count());
    }

    @Test
    void aShutdownEndsTheOpenSpansWithoutPretendingTheCrewFinished() {
        CountDownLatch entered = new CountDownLatch(1);
        CrewService service = service(1, Duration.ofMinutes(1), conversation -> {
            entered.countDown();
            awaitUninterruptibly(gate);
            return "done";
        });
        service.start(TITLE, tasks("a", "b"), ORIGIN);
        await(() -> entered.getCount() == 0);

        service.stop();

        SpanData crew = only("qlawkus.crew");
        assertEquals("interrupted", text(crew, "qlawkus.crew.outcome"));
        assertEquals(2, spans("qlawkus.crew.worker").size());
    }

    @Test
    void crewsRunningSideBySideAndOneThatWaitedEachKeepTheirOwnTrace() {
        timers.setRemoveOnCancelPolicy(true);
        CrewService service = new CrewService(queueing(4, 2, 2, 3, false), new CrewStore(state.resolve("crews")),
                (conversation, prompt, origin) -> {
                    awaitUninterruptibly(gate);
                    return "done";
                }, executor, notices::add, text -> text, Clock.systemUTC(), 0, timers,
                new AgentMeters(new SimpleMeterRegistry()), CrewTracing.of(tracer));
        Crew first = service.start(TITLE, tasks("a"), ORIGIN);
        Crew second = service.start(TITLE, tasks("b"), ORIGIN);
        Crew third = service.start(TITLE, tasks("c"), ORIGIN);

        gate.countDown();
        await(() -> spans("qlawkus.crew").size() == 3);

        List<SpanData> crews = spans("qlawkus.crew");
        assertEquals(List.of(first.id(), second.id(), third.id()).stream().sorted().toList(),
                crews.stream().map(span -> text(span, "qlawkus.crew.id")).sorted().toList());
        for (SpanData crew : crews) {
            List<SpanData> workers = spans("qlawkus.crew.worker").stream()
                    .filter(worker -> worker.getParentSpanId().equals(crew.getSpanId())).toList();
            assertEquals(1, workers.size(), crew.toString());
            assertEquals(crew.getTraceId(), workers.get(0).getTraceId());
            assertEquals(text(crew, "qlawkus.crew.id"), text(workers.get(0), "qlawkus.crew.id"));
            assertEquals("done", text(crew, "qlawkus.crew.outcome"));
        }
    }

    @Test
    void nothingTheOwnerWroteReachesAnAttributeAnEventOrAStatus() {
        CrewService service = service(2, Duration.ofMillis(100), conversation -> {
            if (conversation.endsWith("-a")) {
                throw new IllegalStateException(BRIEF);
            }
            awaitUninterruptibly(gate);
            return BRIEF;
        });

        Crew started = service.start(TITLE, tasks("a", "b"), ORIGIN);
        await(() -> service.status(started.id()).settled());

        List<String> rendered = new ArrayList<>();
        for (SpanData span : exporter.getFinishedSpanItems()) {
            rendered.add(span.getName());
            rendered.add(span.getAttributes().toString());
            rendered.add(span.getStatus().getDescription());
            for (EventData event : span.getEvents()) {
                rendered.add(event.getName());
                rendered.add(event.getAttributes().toString());
            }
        }
        String everything = String.join("|", rendered);
        assertFalse(everything.contains("confidential"), everything);
        assertFalse(everything.contains(TITLE), everything);
        assertFalse(everything.contains("IllegalStateException"), everything);
    }

    @Test
    void aCrewReportsNoOpenTelemetryApiUsageIssue() {
        Logger usage = Logger.getLogger("io.opentelemetry.usage");
        Level previous = usage.getLevel();
        List<LogRecord> issues = new CopyOnWriteArrayList<>();
        Handler capture = new Handler() {
            @Override
            public void publish(LogRecord record) {
                issues.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        usage.setLevel(Level.ALL);
        usage.addHandler(capture);
        try {
            CrewService service = service(2, Duration.ofMillis(100), conversation -> {
                if (conversation.endsWith("-a")) {
                    awaitUninterruptibly(gate);
                }
                return "done";
            });
            Crew timedOut = service.start(TITLE, tasks("a", "b"), ORIGIN);
            await(() -> service.status(timedOut.id()).settled());
            CrewService quiet = new CrewService(settings(true, 4, 1, Duration.ofMinutes(1), 4000, 20),
                    new CrewStore(state.resolve("quiet")), (conversation, prompt, origin) -> "done", executor,
                    notices::add, text -> text, Clock.systemUTC(), 0, timers, new AgentMeters(new SimpleMeterRegistry()),
                    CrewTracing.of(TracerProvider.noop().get("test")));
            Crew plain = quiet.start(TITLE, tasks("a"), ORIGIN);
            await(() -> quiet.status(plain.id()).settled());
        } finally {
            usage.removeHandler(capture);
            usage.setLevel(previous);
        }

        assertEquals(List.of(), issues.stream().map(LogRecord::getMessage).toList(),
                "a usage issue of ours would be hidden by the logger the observability extension silences");
    }

    private CrewService service(int concurrency, Duration timeout, Function<String, String> worker) {
        timers.setRemoveOnCancelPolicy(true);
        return new CrewService(settings(true, 4, concurrency, timeout, 4000, 20),
                new CrewStore(state.resolve("crews")),
                (conversation, prompt, origin) -> worker.apply(conversation), executor, notices::add,
                text -> text, Clock.systemUTC(), 0, timers, new AgentMeters(new SimpleMeterRegistry()),
                CrewTracing.of(tracer));
    }

    private List<SpanData> spans(String name) {
        return exporter.getFinishedSpanItems().stream().filter(span -> span.getName().equals(name)).toList();
    }

    private SpanData only(String name) {
        List<SpanData> found = spans(name);
        assertEquals(1, found.size(), name + ": " + found);
        return found.get(0);
    }

    private SpanData workerSpan(String index) {
        return spans("qlawkus.crew.worker").stream()
                .filter(span -> index.equals(text(span, "gen_ai.agent.name"))).findFirst().orElseThrow();
    }

    private static List<String> eventNames(SpanData span) {
        return span.getEvents().stream().map(EventData::getName).toList();
    }

    private static String text(SpanData span, String key) {
        return span.getAttributes().get(AttributeKey.stringKey(key));
    }

    private static void assertNotEquals(String unexpected, String actual) {
        assertFalse(unexpected.equals(actual), "the crew must not share the trace of the turn that started it");
    }

    private void awaitTermination() {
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
        return List.of(names).stream().map(name -> new CrewTask(name, BRIEF + " " + name)).toList();
    }
}
