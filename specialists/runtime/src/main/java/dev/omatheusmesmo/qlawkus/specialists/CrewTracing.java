package dev.omatheusmesmo.qlawkus.specialists;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.enterprise.inject.Instance;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;

/**
 * Gives a crew one trace. The crew is a new root span, linked (not parented) to the span that started it
 * because the crew outlives that request, and each worker is a child span, so whatever the worker's turn
 * opens (the model call, the tool calls) nests under it and the crew reads as a single tree.
 *
 * <p>
 * Without a {@link Tracer}, which is the case unless the {@code observability} capability is present, every
 * call is a no-op. Attributes and events carry ids, indexes and outcomes only, never the title, a brief or a
 * result: specialist names are owner-defined and a worker is identified by its position in the crew.
 */
final class CrewTracing {

    static final String INTERRUPTED = "interrupted";

    private static final AttributeKey<String> OPERATION = AttributeKey.stringKey("gen_ai.operation.name");
    private static final AttributeKey<String> AGENT = AttributeKey.stringKey("gen_ai.agent.name");
    private static final AttributeKey<String> CREW_ID = AttributeKey.stringKey("qlawkus.crew.id");
    private static final AttributeKey<Long> CREW_WORKERS = AttributeKey.longKey("qlawkus.crew.workers");
    private static final AttributeKey<String> CREW_OUTCOME = AttributeKey.stringKey("qlawkus.crew.outcome");
    private static final AttributeKey<Long> WORKER = AttributeKey.longKey("qlawkus.crew.worker");
    private static final AttributeKey<String> WORKER_OUTCOME = AttributeKey.stringKey("qlawkus.crew.worker.outcome");
    private static final String INVOKE_AGENT = "invoke_agent";
    private static final String CREW_SPAN = "qlawkus.crew";
    private static final String WORKER_SPAN = "qlawkus.crew.worker";

    private final Tracer tracer;

    private CrewTracing(Tracer tracer) {
        this.tracer = tracer;
    }

    static CrewTracing disabled() {
        return new CrewTracing(null);
    }

    static CrewTracing of(Tracer tracer) {
        return new CrewTracing(tracer);
    }

    static CrewTracing of(Instance<Tracer> tracer) {
        return tracer.isResolvable() ? of(tracer.get()) : disabled();
    }

    /** Opens the crew span, linked to the span current on this thread, and one span per worker, all queued. */
    Run begin(String crewId, List<String> workers) {
        if (tracer == null) {
            return Run.NONE;
        }
        var builder = tracer.spanBuilder(CREW_SPAN).setNoParent().setSpanKind(SpanKind.INTERNAL);
        SpanContext starter = Span.current().getSpanContext();
        if (starter.isValid()) {
            builder.addLink(starter);
        }
        Span crew = builder.startSpan();
        crew.setAttribute(OPERATION, INVOKE_AGENT);
        crew.setAttribute(AGENT, "crew");
        crew.setAttribute(CREW_ID, crewId);
        crew.setAttribute(CREW_WORKERS, (long) workers.size());
        Context parent = Context.root().with(crew);
        Map<String, Span> spans = new HashMap<>();
        for (int index = 0; index < workers.size(); index++) {
            Span worker = tracer.spanBuilder(WORKER_SPAN).setParent(parent).setSpanKind(SpanKind.INTERNAL)
                    .startSpan();
            worker.setAttribute(OPERATION, INVOKE_AGENT);
            worker.setAttribute(AGENT, String.valueOf(index));
            worker.setAttribute(CREW_ID, crewId);
            worker.setAttribute(WORKER, (long) index);
            worker.addEvent("queued");
            crew.addEvent("worker.queued", Attributes.of(WORKER, (long) index));
            spans.put(workers.get(index), worker);
        }
        return new Run(crew, spans);
    }

    /**
     * The spans of one crew. Each is ended once: a worker that returns after its outcome was decided, or after
     * the crew concluded, finds nothing left to end. The methods are synchronized because the crew service
     * calls most of them under its monitor while a worker thread enters its own span outside it.
     */
    static final class Run {

        static final Run NONE = new Run(null, Map.of());

        private final Span crew;
        private final Map<String, Span> workers;
        private boolean ended;

        private Run(Span crew, Map<String, Span> workers) {
            this.crew = crew;
            this.workers = new HashMap<>(workers);
        }

        synchronized void started(String worker) {
            Span span = workers.get(worker);
            if (span != null) {
                span.addEvent("started");
            }
        }

        /** Makes the worker's span current on the calling thread, so its turn opens spans beneath it. */
        synchronized Scope enter(String worker) {
            Span span = workers.get(worker);
            return span == null ? Scope.noop() : span.makeCurrent();
        }

        /** Makes the crew's span current, so a measurement recorded inside it can carry the trace as exemplar. */
        synchronized Scope enter() {
            return crew == null ? Scope.noop() : crew.makeCurrent();
        }

        synchronized void workerEnded(String worker, String outcome, boolean failure) {
            Span span = workers.remove(worker);
            if (span == null) {
                return;
            }
            span.setAttribute(WORKER_OUTCOME, outcome);
            span.addEvent(outcome);
            if (failure) {
                span.setStatus(StatusCode.ERROR, outcome);
            }
            span.end();
        }

        synchronized void event(String name) {
            if (crew != null) {
                crew.addEvent(name);
            }
        }

        synchronized void crewEnded(String outcome, boolean failure) {
            if (crew == null || ended) {
                return;
            }
            ended = true;
            crew.setAttribute(CREW_OUTCOME, outcome);
            if (failure) {
                crew.setStatus(StatusCode.ERROR, outcome);
            }
            crew.end();
        }

        /** Ends what is still open when the process stops, as interrupted: the crew has no outcome yet. */
        synchronized void interrupted() {
            workers.keySet().stream().toList().forEach(worker -> workerEnded(worker, INTERRUPTED, false));
            crewEnded(INTERRUPTED, false);
        }
    }
}
