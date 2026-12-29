package dev.omatheusmesmo.qlawkus.decision;

import java.net.URI;
import java.util.List;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.Config;

import dev.omatheusmesmo.qlawkus.egress.EgressEndpoints;
import io.smallrye.common.annotation.Identifier;

/** The decision model in use: the one on the owner's Ollama, or NVIDIA. */
@ApplicationScoped
class DecisionEndpoints implements EgressEndpoints {

    private static final String OLLAMA_ADDRESS = "quarkus.langchain4j.ollama.\"" + OllamaDecisionModelName.NAME
            + "\".base-url";

    private final List<URI> endpoints;

    @Inject
    DecisionEndpoints(OllamaDecisionConfig ollama, @Identifier("nvidia-turn-gate") NvidiaDecisionModel nvidia,
            Config config) {
        if (ollama.enabled()) {
            this.endpoints = EgressEndpoints.addresses(config.getOptionalValue(OLLAMA_ADDRESS, String.class).stream());
        } else {
            this.endpoints = nvidia.configured()
                    ? EgressEndpoints.addresses(Stream.of(NvidiaDecisionModel.NVIDIA_ENDPOINT))
                    : List.of();
        }
    }

    @Override
    public List<URI> endpoints() {
        return endpoints;
    }
}
