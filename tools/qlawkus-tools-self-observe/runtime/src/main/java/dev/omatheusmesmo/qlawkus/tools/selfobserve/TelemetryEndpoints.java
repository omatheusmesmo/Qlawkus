package dev.omatheusmesmo.qlawkus.tools.selfobserve;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.egress.EgressEndpoints;

/** The backends that hold the telemetry of the agent. */
@ApplicationScoped
class TelemetryEndpoints implements EgressEndpoints {

    private final List<URI> endpoints;

    @Inject
    TelemetryEndpoints(SelfObserveConfig config) {
        this.endpoints = !config.enabled() ? List.of()
                : EgressEndpoints.addresses(Stream.of(config.prometheusUrl(), config.tempoUrl(), config.lokiUrl())
                        .flatMap(Optional::stream));
    }

    @Override
    public List<URI> endpoints() {
        return endpoints;
    }
}
