package dev.omatheusmesmo.qlawkus.decision;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.model.decision.DecisionModel;
import dev.omatheusmesmo.qlawkus.redaction.Redaction;
import io.quarkiverse.langchain4j.ModelName;
import io.smallrye.common.annotation.Identifier;

/**
 * Picks the decision model at runtime, so one published image serves both. Ollama wins when it is on and never
 * falls back to NVIDIA: an owner who turned it on asked for the conversation to stay on their own machine.
 */
@ApplicationScoped
class DecisionProviders {

    private final NvidiaDecisionConfig nvidia;
    private final NvidiaDecisionModel nvidiaModel;
    private final OllamaDecisionConfig ollama;
    private final DecisionModel ollamaModel;

    @Inject
    DecisionProviders(NvidiaDecisionConfig nvidia, @Identifier("nvidia-turn-gate") NvidiaDecisionModel nvidiaModel,
            OllamaDecisionConfig ollama, @ModelName(OllamaDecisionModelName.NAME) DecisionModel ollamaModel,
            Redaction redaction) {
        this.nvidia = nvidia;
        this.nvidiaModel = nvidiaModel;
        this.ollama = ollama;
        this.ollamaModel = redaction.enabled() ? new RedactingDecisionModel(ollamaModel, redaction) : ollamaModel;
    }

    Optional<DecisionProvider> active() {
        if (ollama.enabled()) {
            return Optional.of(new DecisionProvider("ollama", "decision", ollama.model(), ollamaModel,
                    DecisionThresholds.of(ollama)));
        }
        if (nvidia.enabled() && nvidiaModel.configured()) {
            return Optional.of(new DecisionProvider("nvidia", "chat", nvidia.model(), nvidiaModel,
                    DecisionThresholds.of(nvidia)));
        }
        return Optional.empty();
    }
}
