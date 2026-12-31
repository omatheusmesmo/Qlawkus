package dev.omatheusmesmo.qlawkus.decision;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.decision.ollama")
public interface OllamaDecisionConfig extends ExtractorThresholds {

    /**
     * Whether a decision model on your own Ollama answers instead of NVIDIA. While it is on, no text goes to
     * NVIDIA for a decision, even when Ollama does not answer.
     */
    @WithDefault("false")
    boolean enabled();

    /** Ollama decision model, pulled beforehand. The server must be Ollama 0.35.0 or later. */
    @WithDefault("tev1:0.8b")
    String model();

    /**
     * Minimum yes score for the memory review to delete a fact as a rewording of another. Deleting cannot be
     * undone, so the default is high for the default model, which scores a plain rewording lower than NVIDIA does.
     */
    @WithDefault("0.75")
    @DecimalMin("0")
    @DecimalMax("1")
    double duplicateThreshold();

    /**
     * Minimum yes score for the memory review to report that two facts contradict each other. Nothing is deleted, but
     * each report asks for a decision of the owner.
     */
    @WithDefault("0.8")
    @DecimalMin("0")
    @DecimalMax("1")
    double contradictionThreshold();
}
