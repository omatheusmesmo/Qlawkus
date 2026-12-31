package dev.omatheusmesmo.qlawkus.decision;

import java.time.Duration;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.langchain4j.model.decision.request.DecisionRequest;
import dev.langchain4j.model.decision.request.YesNoQuestion;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;

/** Asks one yes/no question to a provider, with a span and a timer that never carry the text. */
@ApplicationScoped
class DecisionCall {

    private final AgentMeters meters;
    private final Tracer tracer;

    @Inject
    DecisionCall(AgentMeters meters, Instance<Tracer> tracer) {
        this(meters, tracer.isResolvable() ? tracer.get() : OpenTelemetry.noop().getTracer("qlawkus.decision"));
    }

    DecisionCall(AgentMeters meters, Tracer tracer) {
        this.meters = meters;
        this.tracer = tracer;
    }

    boolean yes(DecisionProvider provider, String questionId, String question, String input) {
        return yes(provider, questionId, YesNoQuestion.from(question), input);
    }

    boolean yes(DecisionProvider provider, String questionId, YesNoQuestion question, String input) {
        var request = DecisionRequest.builder().input(input).question(questionId, question).build();
        long started = System.nanoTime();
        var span = tracer.spanBuilder("qlawkus.decision." + provider.name())
                .setSpanKind(SpanKind.CLIENT)
                .setAttribute("gen_ai.operation.name", provider.operation())
                .setAttribute("gen_ai.provider.name", provider.name())
                .setAttribute("gen_ai.request.model", provider.model())
                .setAttribute("qlawkus.decision.question", questionId)
                .startSpan();
        try (var scope = span.makeCurrent()) {
            return provider.decisions().decide(request).yesNo(questionId).probability() >= provider.thresholds()
                    .forQuestion(questionId);
        } catch (RuntimeException e) {
            span.setStatus(StatusCode.ERROR, e.getClass().getSimpleName());
            throw e;
        } finally {
            span.end();
            meters.turnGateDuration(questionId, Duration.ofNanos(System.nanoTime() - started));
        }
    }
}
