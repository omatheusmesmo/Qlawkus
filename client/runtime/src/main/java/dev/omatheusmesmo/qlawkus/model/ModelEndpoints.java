package dev.omatheusmesmo.qlawkus.model;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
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
        ActiveModel active = ActiveModel.of(config);
        this.endpoints = EgressEndpoints.addresses(Stream.concat(
                tiers.stream().flatMap(tier -> Stream.of("chat-model", "embedding-model")
                        .flatMap(kind -> active.endpoint(tier, kind).stream())),
                config.getOptionalValue("qlawkus.embedding.base-url", String.class).stream()));
    }

    @Override
    public List<URI> endpoints() {
        return endpoints;
    }

}
