package dev.omatheusmesmo.qlawkus.tools.mcp;

import java.net.URI;
import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.egress.EgressEndpoints;
import dev.omatheusmesmo.qlawkus.tools.mcp.McpConfig.Server;

/**
 * The MCP servers of the configuration. One added later is not here, because the model can add it: were it let through,
 * the model could reach any host by calling it an MCP server.
 */
@ApplicationScoped
class McpEndpoints implements EgressEndpoints {

    private final List<URI> endpoints;

    @Inject
    McpEndpoints(McpConfig config) {
        this.endpoints = EgressEndpoints
                .addresses(
                        config.servers().values().stream().filter(Server::enabled).map(Server::url).flatMap(Optional::stream));
    }

    @Override
    public List<URI> endpoints() {
        return endpoints;
    }
}
