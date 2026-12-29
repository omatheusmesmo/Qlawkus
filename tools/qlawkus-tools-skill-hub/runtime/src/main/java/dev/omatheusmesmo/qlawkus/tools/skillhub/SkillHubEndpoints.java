package dev.omatheusmesmo.qlawkus.tools.skillhub;

import java.net.URI;
import java.util.List;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.egress.EgressEndpoints;

/**
 * The registries of the owner, and GitHub, which holds what they list. Any other source is named by whoever asks for the
 * install, which can be the model, so the owner lists its host.
 */
@ApplicationScoped
class SkillHubEndpoints implements EgressEndpoints {

    private final List<URI> endpoints;

    @Inject
    SkillHubEndpoints(SkillHubConfig config) {
        this.endpoints = !config.enabled() ? List.of()
                : EgressEndpoints.addresses(Stream.concat(
                        Stream.of(config.baseUrl(), HttpSkillHub.GITHUB_RAW, HttpSkillHub.GITHUB_API),
                        config.wellKnownHosts().stream().flatMap(List::stream).map(HttpSkillHub::normalizeWellKnown)));
    }

    @Override
    public List<URI> endpoints() {
        return endpoints;
    }
}
