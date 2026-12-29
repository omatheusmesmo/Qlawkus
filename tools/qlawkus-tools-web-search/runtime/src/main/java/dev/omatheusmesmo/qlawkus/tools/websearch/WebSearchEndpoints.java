package dev.omatheusmesmo.qlawkus.tools.websearch;

import java.net.URI;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.egress.EgressEndpoints;

/** The SearXNG instance of the owner. The engines it asks are reached by it and not by the agent. */
@ApplicationScoped
class WebSearchEndpoints implements EgressEndpoints {

    private final List<URI> endpoints;

    @Inject
    WebSearchEndpoints(WebSearchConfig config) {
        this.endpoints = EgressEndpoints.addresses(config.baseUrl().stream());
    }

    @Override
    public List<URI> endpoints() {
        return endpoints;
    }
}
