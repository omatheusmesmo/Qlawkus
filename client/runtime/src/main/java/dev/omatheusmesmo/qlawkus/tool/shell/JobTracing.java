package dev.omatheusmesmo.qlawkus.tool.shell;

import jakarta.enterprise.inject.Instance;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;

/**
 * One span per background job, so a slow build shows in the trace of the turn that started it. The span is a child
 * of the span current when the job starts (the turn, which usually ends long before the job) and a root when there is
 * none. It is not made current: it belongs to no thread, and ends when the job does. It carries the state and the exit
 * code only. The command and the label never reach it, because a filter can miss what they hold.
 *
 * <p>
 * Without a {@code Tracer} bean (the {@code observability} capability is absent) every call is a no-op.
 */
final class JobTracing {

    static final String SPAN = "qlawkus.shell.job";

    private static final AttributeKey<String> STATE = AttributeKey.stringKey("qlawkus.shell.job.state");
    private static final AttributeKey<Long> EXIT_CODE = AttributeKey.longKey("qlawkus.shell.job.exit_code");

    private final Tracer tracer;

    private JobTracing(Tracer tracer) {
        this.tracer = tracer;
    }

    static JobTracing of(Tracer tracer) {
        return new JobTracing(tracer);
    }

    static JobTracing of(Instance<Tracer> tracer) {
        return new JobTracing(tracer.isResolvable() ? tracer.get() : null);
    }

    Span begin() {
        if (tracer == null) {
            return Span.getInvalid();
        }
        return tracer.spanBuilder(SPAN).setSpanKind(SpanKind.INTERNAL).startSpan();
    }

    void end(Span span, String state, Integer exitCode) {
        span.setAttribute(STATE, state);
        if (exitCode != null) {
            span.setAttribute(EXIT_CODE, (long) exitCode);
        }
        if (!"exited".equals(state) || exitCode == null || exitCode != 0) {
            span.setStatus(StatusCode.ERROR);
        }
        span.end();
    }
}
