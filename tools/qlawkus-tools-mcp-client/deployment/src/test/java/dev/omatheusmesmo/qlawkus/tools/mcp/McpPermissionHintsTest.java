package dev.omatheusmesmo.qlawkus.tools.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionMatrix;
import dev.omatheusmesmo.qlawkus.permission.PermissionPresets;
import dev.omatheusmesmo.qlawkus.permission.PermissionState;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.DynamicToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class McpPermissionHintsTest {

    @TempDir
    Path root;

    @Test
    void mapsEveryHintCombinationWithFailClosedSemantics() throws Exception {
        try (var server = new FakeMcpHttpServer(); var fixture = new McpFixture(root)) {
            server.protocol.customTools = List.of(
                    new FakeMcpProtocol.ToolSpec("readOnlyOnly", "read", true, null),
                    new FakeMcpProtocol.ToolSpec("readOnlySafe", "read safe", true, false),
                    new FakeMcpProtocol.ToolSpec("destructiveOnly", "drop", null, true),
                    new FakeMcpProtocol.ToolSpec("destructiveNotRead", "drop", false, true),
                    new FakeMcpProtocol.ToolSpec("conflicting", "conflict", true, true),
                    new FakeMcpProtocol.ToolSpec("bothFalse", "write", false, false),
                    new FakeMcpProtocol.ToolSpec("readOnlyFalseOnly", "write", false, null),
                    new FakeMcpProtocol.ToolSpec("destructiveFalseOnly", "write", null, false),
                    new FakeMcpProtocol.ToolSpec("noAnnotations", "plain", null, null));
            fixture.registry.put(http("docs", server));
            McpToolAccessProvider provider = new McpToolAccessProvider(fixture.registry);

            assertClassified(provider, "mcp_docs_readOnlyOnly", AccessClass.READ, "readOnlyHint=true");
            assertClassified(provider, "mcp_docs_readOnlySafe", AccessClass.READ, "readOnlyHint=true");
            assertClassified(provider, "mcp_docs_destructiveOnly", AccessClass.DELETE, "destructiveHint=true");
            assertClassified(provider, "mcp_docs_destructiveNotRead", AccessClass.DELETE, "destructiveHint=true");
            assertClassified(provider, "mcp_docs_conflicting", AccessClass.DELETE, "destructiveHint=true");
            assertClassified(provider, "mcp_docs_bothFalse", AccessClass.EXECUTE, "MCP");
            assertClassified(provider, "mcp_docs_readOnlyFalseOnly", AccessClass.EXECUTE, "MCP");
            assertClassified(provider, "mcp_docs_destructiveFalseOnly", AccessClass.EXECUTE, "MCP");
            assertClassified(provider, "mcp_docs_noAnnotations", AccessClass.EXECUTE, "MCP");

            PermissionMatrix matrix = new PermissionMatrix(
                    PermissionState.empty().withPreset("readonly", PermissionPresets.find("readonly").orElseThrow()),
                    PermissionState.empty(), List.of(), new ToolAccessRegistry(List.of()), List.of(provider));
            assertEquals(PermissionLevel.ALLOW, matrix.resolve("mcp_docs_readOnlyOnly").level());
            assertEquals(PermissionLevel.DENY, matrix.resolve("mcp_docs_conflicting").level());
            assertEquals(PermissionLevel.DENY, matrix.resolve("mcp_docs_noAnnotations").level());
        }
    }

    @Test
    void removingDisablingOrRecyclingAConnectionClearsItsHints() throws Exception {
        try (var server = new FakeMcpHttpServer(); var fixture = new McpFixture(root)) {
            server.protocol.customTools = List.of(
                    new FakeMcpProtocol.ToolSpec("read", "read", true, false));
            fixture.registry.put(http("docs", server));
            McpToolAccessProvider provider = new McpToolAccessProvider(fixture.registry);
            assertEquals(AccessClass.READ, provider.classify("mcp_docs_read").orElseThrow().accessClass());

            fixture.registry.put(new McpConnection("docs", McpTransport.HTTP, false, server.url(),
                    List.of(), Map.of(), Map.of(), null));
            assertEquals(Optional.empty(), provider.classify("mcp_docs_read"));

            fixture.registry.put(http("docs", server));
            assertEquals(AccessClass.READ, provider.classify("mcp_docs_read").orElseThrow().accessClass());

            server.failCalls = true;
            server.failDiscovery = true;
            McpRegistryContractTest.invoke(fixture.tools(), "mcp_docs_read", "ping");
            assertEquals(Optional.empty(), provider.classify("mcp_docs_read"));

            server.failCalls = false;
            server.failDiscovery = false;
            fixture.registry.test("docs");
            assertEquals(AccessClass.READ, provider.classify("mcp_docs_read").orElseThrow().accessClass());

            fixture.registry.remove("docs");
            assertEquals(Optional.empty(), provider.classify("mcp_docs_read"));
        }
    }

    @Test
    void refreshingAConnectionReplacesStaleHintsAndPreservesThemWhenRefreshFails() throws Exception {
        try (var server = new FakeMcpHttpServer();
                var broken = new FakeMcpHttpServer();
                var fixture = new McpFixture(root)) {
            server.protocol.customTools = List.of(
                    new FakeMcpProtocol.ToolSpec("search", "search", true, false),
                    new FakeMcpProtocol.ToolSpec("legacy", "legacy", true, false));
            fixture.registry.put(http("docs", server));
            McpToolAccessProvider provider = new McpToolAccessProvider(fixture.registry);

            assertEquals(AccessClass.READ, provider.classify("mcp_docs_search").orElseThrow().accessClass());
            assertEquals(AccessClass.READ, provider.classify("mcp_docs_legacy").orElseThrow().accessClass());

            broken.failDiscovery = true;
            try {
                fixture.registry.put(http("docs", broken));
            } catch (McpRegistryException expected) {
            }
            assertEquals(AccessClass.READ, provider.classify("mcp_docs_search").orElseThrow().accessClass());

            server.protocol.customTools = List.of(
                    new FakeMcpProtocol.ToolSpec("search", "search", false, true));
            fixture.registry.put(http("docs", server));

            assertEquals(AccessClass.DELETE, provider.classify("mcp_docs_search").orElseThrow().accessClass());
            assertEquals(Optional.empty(), provider.classify("mcp_docs_legacy"));
        }
    }

    private static void assertClassified(McpToolAccessProvider provider, String tool, AccessClass expectedClass,
            String expectedSourceSubstring) {
        DynamicToolAccess access = provider.classify(tool)
                .orElseThrow(() -> new AssertionError("Expected classification for " + tool));
        assertEquals(expectedClass, access.accessClass(), tool);
        assertTrue(access.source().contains(expectedSourceSubstring),
                "Expected '" + expectedSourceSubstring + "' in '" + access.source() + "'");
    }

    private static McpConnection http(String id, FakeMcpHttpServer server) {
        return new McpConnection(id, McpTransport.HTTP, true, server.url(), List.of(), Map.of(), Map.of(), null);
    }
}
