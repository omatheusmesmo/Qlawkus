package dev.omatheusmesmo.qlawkus.model;

import java.util.Iterator;
import java.util.List;
import java.util.function.Supplier;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.inject.Inject;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.redaction.Redaction;
import io.quarkiverse.langchain4j.ModelName;
import io.quarkus.logging.Log;

/**
 * Wraps the primary embedding model with retries, a circuit breaker and a switch to the Ollama
 * fallback, all from {@link EmbeddingGuard}. Both get the text with its sensitive values hidden when
 * {@code qlawkus.redaction} is on.
 */
@Alternative
@Priority(1)
@ApplicationScoped
public class FallbackEmbeddingModel implements EmbeddingModel {

    private final EmbeddingModel delegate;
    private final EmbeddingModel fallback;
    private final EmbeddingGuard guard;
    private final ModelFallbackConfig config;
    private final Redaction redaction;

    @Inject
    public FallbackEmbeddingModel(
            @PrimaryEmbedding EmbeddingModel delegate,
            @ModelName("fallback") EmbeddingModel fallback,
            EmbeddingGuard guard,
            ModelFallbackConfig config,
            Redaction redaction) {
        this.delegate = delegate;
        this.fallback = fallback;
        this.guard = guard;
        this.config = config;
        this.redaction = redaction;
        Log.info("FallbackEmbeddingModel initialized with @ModelName(\"primary\") delegate");
    }

    @Override
    public Response<Embedding> embed(String text) {
        String hidden = redaction.hide(text);
        return executeWithFallback(() -> delegate.embed(hidden), () -> fallback.embed(hidden));
    }

    @Override
    public Response<Embedding> embed(TextSegment segment) {
        TextSegment hidden = hide(List.of(segment)).getFirst();
        return executeWithFallback(() -> delegate.embed(hidden), () -> fallback.embed(hidden));
    }

    @Override
    public Response<List<Embedding>> embedAll(List<TextSegment> textSegments) {
        List<TextSegment> hidden = hide(textSegments);
        return executeWithFallback(() -> delegate.embedAll(hidden), () -> fallback.embedAll(hidden));
    }

    private List<TextSegment> hide(List<TextSegment> segments) {
        if (!redaction.enabled()) {
            return segments;
        }
        Iterator<String> texts = redaction.hide(segments.stream().map(TextSegment::text).toList()).iterator();
        return segments.stream().map(segment -> TextSegment.from(texts.next(), segment.metadata())).toList();
    }

    @Override
    public int dimension() {
        return delegate.dimension();
    }

    private <T> T executeWithFallback(Supplier<T> primary, Supplier<T> fallbackCall) {
        if (!config.fallbackEnabled()) {
            return guard.callPrimaryOnly(primary);
        }
        return guard.call(primary, fallbackCall);
    }
}
