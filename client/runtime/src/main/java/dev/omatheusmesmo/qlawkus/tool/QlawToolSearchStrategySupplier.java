package dev.omatheusmesmo.qlawkus.tool;

import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.service.tool.search.ToolSearchStrategy;
import dev.langchain4j.service.tool.search.vector.VectorToolSearchStrategy;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;

/**
 * Explicitly selected by AgentService. Deliberately not a ToolSearchStrategy bean:
 * Quarkus would otherwise auto-enable it on every unrelated AI service as well.
 */
@ApplicationScoped
public class QlawToolSearchStrategySupplier implements Supplier<ToolSearchStrategy> {

    private final AgentConfig config;
    private final EmbeddingModel embeddingModel;

    @Inject
    public QlawToolSearchStrategySupplier(AgentConfig config, EmbeddingModel embeddingModel) {
        this.config = config;
        this.embeddingModel = embeddingModel;
    }

    @Override
    public ToolSearchStrategy get() {
        return config.toolSearch().enabled() ? new VectorToolSearchStrategy(embeddingModel) : null;
    }
}
