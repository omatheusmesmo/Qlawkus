package dev.omatheusmesmo.qlawkus.tools.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The model can add a connection, so only a server of the configuration is reached without being on the list. */
class McpEndpointsTest {

    @Test
    void onlyTheServersOfTheConfigurationNeedNoEntry(@TempDir Path root) throws Exception {
        try (McpFixture fixture = new McpFixture(root,
                "qlawkus.mcp.servers.configured.url", "http://127.0.0.1:1/mcp",
                "qlawkus.mcp.servers.off.url", "http://127.0.0.1:2/mcp",
                "qlawkus.mcp.servers.off.enabled", "false")) {
            fixture.registry.put(new McpConnection("added", McpTransport.HTTP, false, "http://127.0.0.1:3/mcp", List.of(),
                    Map.of(), Map.of(), null));

            assertEquals(List.of(URI.create("http://127.0.0.1:1/mcp")), new McpEndpoints(fixture.config).endpoints());
        }
    }
}
