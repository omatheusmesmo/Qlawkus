package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanId;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;

/**
 * Each job is one span, so a slow build shows in the trace of the turn that started it. The span carries the state
 * and exit code the job ended with and never the command or the label, which can hold what a secret filter missed.
 */
@DisabledOnOs(OS.WINDOWS)
class JobSpanTest {

    private static final AttributeKey<String> STATE = AttributeKey.stringKey("qlawkus.shell.job.state");
    private static final AttributeKey<Long> EXIT = AttributeKey.longKey("qlawkus.shell.job.exit_code");

    private final InMemorySpanExporter exporter = InMemorySpanExporter.create();
    private final SdkTracerProvider provider = SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build();
    private final Tracer tracer = provider.get("test");

    @TempDir
    Path root;

    @AfterEach
    void close() {
        provider.close();
    }

    @Test
    void aJobSpanIsAChildOfTheTurnThatStartedItAndOutlivesIt() throws Exception {
        JobRegistry jobs = new JobFixture(root).registry(tracer);
        Span turn = tracer.spanBuilder("turn").startSpan();
        JobInfo started;
        try (Scope ignored = turn.makeCurrent()) {
            started = jobs.start("conversation-a", "sleep 1; exit 0", null, "build");
        } finally {
            turn.end();
        }
        assertTrue(exporter.getFinishedSpanItems().stream().noneMatch(span -> span.getName().equals("qlawkus.shell.job")),
                "the span must stay open while the job runs");
        awaitEnd(jobs, started);

        SpanData span = jobSpan();
        assertEquals(turn.getSpanContext().getSpanId(), span.getParentSpanId());
        assertEquals("exited", span.getAttributes().get(STATE));
        assertEquals(0L, span.getAttributes().get(EXIT));
        assertEquals(StatusCode.UNSET, span.getStatus().getStatusCode());
    }

    @Test
    void withNoTurnOpenTheJobSpanIsARoot() throws Exception {
        JobRegistry jobs = new JobFixture(root).registry(tracer);
        JobInfo started = jobs.start("conversation-a", "exit 0", null, "build");
        awaitEnd(jobs, started);

        assertEquals(SpanId.getInvalid(), jobSpan().getParentSpanId());
    }

    @Test
    void aFailingJobMarksItsSpanAsAnError() throws Exception {
        JobRegistry jobs = new JobFixture(root).registry(tracer);
        JobInfo started = jobs.start("conversation-a", "exit 3", null, "build");
        awaitEnd(jobs, started);

        SpanData span = jobSpan();
        assertEquals(StatusCode.ERROR, span.getStatus().getStatusCode());
        assertEquals(3L, span.getAttributes().get(EXIT));
    }

    @Test
    void aStoppedJobEndsItsSpanWithTheStateKilled() throws Exception {
        JobRegistry jobs = new JobFixture(root).registry(tracer);
        JobInfo started = jobs.start("conversation-a", "sleep 30", null, "long");

        jobs.stopAny(started.id());

        assertEquals("killed", jobSpan().getAttributes().get(STATE));
    }

    @Test
    void theSpanNeverCarriesTheCommandOrTheLabel() throws Exception {
        JobRegistry jobs = new JobFixture(root).registry(tracer);
        JobInfo started = jobs.start("conversation-a", "echo visible-command-text", null, "visible-label-text");
        awaitEnd(jobs, started);

        String everything = jobSpan().getAttributes().toString() + jobSpan().getName() + jobSpan().getEvents();
        assertFalse(everything.contains("visible-command-text"), everything);
        assertFalse(everything.contains("visible-label-text"), everything);
    }

    private void awaitEnd(JobRegistry jobs, JobInfo started) {
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !"running".equals(jobs.status("conversation-a", started.id()).state()));
        await().atMost(Duration.ofSeconds(10)).until(() -> exporter.getFinishedSpanItems().stream()
                .anyMatch(span -> span.getName().equals("qlawkus.shell.job")));
    }

    private SpanData jobSpan() {
        await().atMost(Duration.ofSeconds(10)).until(() -> !exporter.getFinishedSpanItems().isEmpty());
        List<SpanData> spans = exporter.getFinishedSpanItems().stream()
                .filter(span -> span.getName().equals("qlawkus.shell.job")).toList();
        assertEquals(1, spans.size());
        return spans.get(0);
    }
}
