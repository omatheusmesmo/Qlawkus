package dev.omatheusmesmo.qlawkus.decision;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;

import io.smallrye.config.WithDefault;

/** The minimum yes score of each extractor, which every decision provider sets on its own scale. */
public interface ExtractorThresholds {

    /** Minimum yes score for the durable-fact extractor. */
    @WithDefault("0.5")
    @DecimalMin("0")
    @DecimalMax("1")
    double durableFactThreshold();

    /** Minimum yes score for the reusable-procedure extractor. */
    @WithDefault("0.5")
    @DecimalMin("0")
    @DecimalMax("1")
    double reusableProcedureThreshold();

    /** Minimum yes score for the achievement extractor. */
    @WithDefault("0.5")
    @DecimalMin("0")
    @DecimalMax("1")
    double achievementThreshold();
}
