package dev.omatheusmesmo.qlawkus.cognition;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.FactsConfig;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;

/**
 * Stamps the {@code origin} of a fact and, for one the agent only observed, the instant it stops being valid.
 * Used by every writer of facts, so the metadata keys and the default expiry live in one place.
 */
@ApplicationScoped
public class FactLifetimes {

    private final Duration observedTtl;

    @Inject
    public FactLifetimes(FactsConfig config) {
        this(config.observedTtl());
    }

    FactLifetimes(Duration observedTtl) {
        this.observedTtl = observedTtl;
    }

    /** A copy of {@code base} with the origin set, and an expiry added when the fact was only observed. */
    public Map<String, Object> stamp(Map<String, Object> base, FactOrigin origin, Instant now) {
        Map<String, Object> metadata = new HashMap<>(base);
        metadata.put(FactOrigin.KEY, origin.value());
        if (origin == FactOrigin.OBSERVED) {
            metadata.put(FactExpiry.KEY, FactExpiry.stamp(now.plus(observedTtl)));
        }
        return metadata;
    }
}
