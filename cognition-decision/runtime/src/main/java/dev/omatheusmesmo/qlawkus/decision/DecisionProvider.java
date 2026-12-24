package dev.omatheusmesmo.qlawkus.decision;

import dev.langchain4j.model.decision.DecisionModel;

/**
 * The decision model that answers now.
 *
 * @param name the provider as telemetry names it
 * @param operation the GenAI operation of one decision on that provider
 */
record DecisionProvider(String name, String operation, String model, DecisionModel decisions,
        DecisionThresholds thresholds) {
}
