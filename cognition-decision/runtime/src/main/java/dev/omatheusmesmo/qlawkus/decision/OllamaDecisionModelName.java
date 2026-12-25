package dev.omatheusmesmo.qlawkus.decision;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.model.ollama.OllamaDecisionModel.OllamaDecisionModelBuilder;
import io.quarkiverse.langchain4j.ModelBuilderCustomizer;
import io.quarkiverse.langchain4j.ModelName;

/**
 * Applies {@link OllamaDecisionConfig#model()} to the Ollama decision model. The extension fixes its own
 * {@code model-id} at build time, and the published image must be able to change the model without a rebuild. A decision is not
 * retried: a late one is worth less than the generation it would save.
 */
@ApplicationScoped
@ModelName(OllamaDecisionModelName.NAME)
class OllamaDecisionModelName implements ModelBuilderCustomizer<OllamaDecisionModelBuilder> {

    static final String NAME = "decision";

    private final OllamaDecisionConfig config;

    @Inject
    OllamaDecisionModelName(OllamaDecisionConfig config) {
        this.config = config;
    }

    @Override
    public void customize(OllamaDecisionModelBuilder builder) {
        builder.modelName(config.model()).maxRetries(0);
    }
}
