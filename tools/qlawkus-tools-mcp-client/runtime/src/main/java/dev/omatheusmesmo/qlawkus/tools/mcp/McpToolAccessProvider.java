package dev.omatheusmesmo.qlawkus.tools.mcp;

import dev.omatheusmesmo.qlawkus.tool.access.DynamicToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.DynamicToolAccessProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Optional;

/**
 * Exposes live MCP tool access classifications derived from discovered {@code readOnlyHint} and
 * {@code destructiveHint} annotations to the core permission matrix.
 */
@ApplicationScoped
public class McpToolAccessProvider implements DynamicToolAccessProvider {

    private final McpRegistry registry;

    @Inject
    public McpToolAccessProvider(McpRegistry registry) {
        this.registry = registry;
    }

    @Override
    public Optional<DynamicToolAccess> classify(String toolName) {
        return registry.toolAccess(toolName);
    }
}
