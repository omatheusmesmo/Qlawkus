package dev.omatheusmesmo.qlawkus.tools.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class McpPermissionIntegrationTest {

    private static final PermissionService.Actor ADMIN = PermissionService.Actor.admin("test");
    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot(null, null, null);

    @Inject
    McpRegistry registry;

    @Inject
    PermissionService permissions;

    @Inject
    PermissionPolicy policy;

    @Inject
    QlawToolProvider provider;

    @BeforeEach
    @AfterEach
    void clean() {
        registry.list().forEach(connection -> registry.remove(connection.id()));
        permissions.reset(ADMIN, ORIGIN);
    }

    @Test
    void readonlyPresetAllowsReadOnlyMcpToolsAndHidesDestructiveConflictingAndPlainOnes() throws Exception {
        try (var server = new FakeMcpHttpServer()) {
            server.protocol.customTools = List.of(
                    new FakeMcpProtocol.ToolSpec("search", "search docs", true, false),
                    new FakeMcpProtocol.ToolSpec("drop", "drop index", false, true),
                    new FakeMcpProtocol.ToolSpec("conflict", "conflicting hints", true, true),
                    new FakeMcpProtocol.ToolSpec("plain", "no hints", null, null));
            registry.put(new McpConnection("docs", McpTransport.HTTP, true, server.url(),
                    List.of(), Map.of(), Map.of(), null));

            permissions.applyPreset("readonly", ADMIN, ORIGIN);

            Set<String> catalog = provider.provideTools(null).tools().keySet().stream()
                    .map(ToolSpecification::name)
                    .collect(Collectors.toSet());
            assertTrue(catalog.contains("mcp_docs_search"), catalog.toString());
            assertFalse(catalog.contains("mcp_docs_drop"), catalog.toString());
            assertFalse(catalog.contains("mcp_docs_conflict"), catalog.toString());
            assertFalse(catalog.contains("mcp_docs_plain"), catalog.toString());

            PermissionService.Explanation searchExplain = permissions.explain("mcp_docs_search");
            assertEquals("external", searchExplain.group());
            assertEquals(AccessClass.READ, searchExplain.accessClass());
            assertEquals(PermissionLevel.ALLOW, searchExplain.level());
            assertTrue(searchExplain.reasons().stream().anyMatch(r -> r.contains("MCP hint readOnlyHint=true")),
                    searchExplain.reasons().toString());
            assertTrue(searchExplain.reasons().stream().noneMatch(r -> r.contains("No build-time class is known")),
                    searchExplain.reasons().toString());

            PermissionService.Explanation dropExplain = permissions.explain("mcp_docs_drop");
            assertEquals(AccessClass.DELETE, dropExplain.accessClass());
            assertEquals(PermissionLevel.DENY, dropExplain.level());
            assertTrue(dropExplain.reasons().stream().anyMatch(r -> r.contains("MCP hint destructiveHint=true")),
                    dropExplain.reasons().toString());

            PermissionService.Explanation conflictExplain = permissions.explain("mcp_docs_conflict");
            assertEquals(AccessClass.DELETE, conflictExplain.accessClass());
            assertEquals(PermissionLevel.DENY, conflictExplain.level());
            assertTrue(conflictExplain.reasons().stream().anyMatch(r -> r.contains("MCP hint destructiveHint=true")),
                    conflictExplain.reasons().toString());

            assertEquals(PermissionLevel.ALLOW, policy.levelOf("mcp_docs_search"));
            assertEquals(PermissionLevel.DENY, policy.levelOf("mcp_docs_drop"));
            assertEquals(PermissionLevel.DENY, policy.levelOf("mcp_docs_conflict"));
            assertEquals(PermissionLevel.DENY, policy.levelOf("mcp_docs_plain"));

            registry.remove("docs");

            PermissionService.Explanation afterRemove = permissions.explain("mcp_docs_search");
            assertEquals(AccessClass.EXECUTE, afterRemove.accessClass());
            assertEquals(PermissionLevel.DENY, afterRemove.level());
            assertTrue(afterRemove.reasons().stream().anyMatch(r -> r.contains("No build-time class is known")),
                    afterRemove.reasons().toString());
        }
    }
}
