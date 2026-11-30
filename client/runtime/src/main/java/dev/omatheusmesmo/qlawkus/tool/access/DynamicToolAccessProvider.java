package dev.omatheusmesmo.qlawkus.tool.access;

import java.util.Optional;

/**
 * Runtime SPI for extensions that supply tools outside build-time {@code @QlawTool} scanning
 * (such as remote MCP tools) to classify a tool dynamically.
 */
@FunctionalInterface
public interface DynamicToolAccessProvider {

    /**
     * Returns the dynamic access classification for {@code toolName}, or empty if this provider
     * does not classify it.
     */
    Optional<DynamicToolAccess> classify(String toolName);
}
