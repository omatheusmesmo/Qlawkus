package dev.omatheusmesmo.qlawkus.langfuse;

import org.jboss.logmanager.MDC;

import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import io.opentelemetry.api.baggage.Baggage;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;

/** Marks each span with its session and workload, and hands the Langfuse processor only the metadata of it. */
record MetadataOnlySpanProcessor(SpanProcessor langfuse) implements SpanProcessor {

    @Override
    public void onStart(Context parentContext, ReadWriteSpan span) {
        String conversation = MDC.get("conversation");
        if (conversation == null || conversation.isBlank()) {
            conversation = Baggage.fromContext(parentContext).getEntryValue("gen_ai.conversation.id");
        }
        if (conversation != null && !conversation.isBlank()) {
            span.setAttribute(MetadataOnlySpan.TURN_SESSION, MetadataOnlySpan.sessionId(conversation));
        }
        String workload = MDC.get("workload");
        span.setAttribute(MetadataOnlySpan.WORKLOAD, workload != null ? workload : WorkloadContext.current());
    }

    @Override
    public boolean isStartRequired() {
        return true;
    }

    @Override
    public void onEnd(ReadableSpan span) {
        langfuse.onEnd(new MetadataOnlySpan(span));
    }

    @Override
    public boolean isEndRequired() {
        return true;
    }

    @Override
    public CompletableResultCode shutdown() {
        return langfuse.shutdown();
    }

    @Override
    public CompletableResultCode forceFlush() {
        return langfuse.forceFlush();
    }

    @Override
    public void close() {
        langfuse.close();
    }
}
