package dev.omatheusmesmo.qlawkus.model;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.Config;

import dev.omatheusmesmo.qlawkus.egress.EgressEndpoints;

/**
 * The addresses of the model tiers in use, read from the same keys their clients read, so that enforcing a list of hosts
 * never cuts the agent off from its own model.
 */
@ApplicationScoped
public class ModelEndpoints implements EgressEndpoints {

    private static final String OLLAMA = "ollama";

    /** Where the Ollama client goes when it has no address. */
    private static final String OLLAMA_ADDRESS = "http://localhost:11434";

    private final List<URI> endpoints;

    @Inject
    public ModelEndpoints(Config config, ModelFallbackConfig fallback) {
        List<String> tiers = new ArrayList<>(List.of(ServedTier.PRIMARY));
        if (fallback.secondaryEnabled()) {
            tiers.add(ServedTier.SECONDARY);
        }
        if (fallback.fallbackEnabled()) {
            tiers.add(ServedTier.FALLBACK);
        }
        this.endpoints = Stream.concat(
                tiers.stream().flatMap(tier -> Stream.of("chat-model", "embedding-model")
                        .flatMap(kind -> address(config, tier, kind).stream())),
                config.getOptionalValue("qlawkus.embedding.base-url", String.class).stream())
                .distinct().map(URI::create).toList();
    }

    @Override
    public List<URI> endpoints() {
        return endpoints;
    }

    private static Optional<String> address(Config config, String tier, String kind) {
        return config.getOptionalValue("quarkus.langchain4j.\"%s\".%s.provider".formatted(tier, kind), String.class)
                .flatMap(provider -> config
                        .getOptionalValue("quarkus.langchain4j.%s.\"%s\".base-url".formatted(provider, tier), String.class)
                        .or(() -> OLLAMA.equals(provider) ? Optional.of(OLLAMA_ADDRESS) : Optional.empty()));
    }
}
