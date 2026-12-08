package dev.omatheusmesmo.qlawkus.tools.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.service.tool.ToolProviderResult;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStore;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Verifies that remote MCP tools contributed via {@link McpToolContributor} can be gated with
 * {@code ask}, execute once on owner approval, stay unexecuted on denial, and fail cleanly when the
 * server disconnects or policy turns {@code deny}.
 */
@QuarkusTest
class McpToolApprovalResumeTest {

    private static final PermissionService.Actor ADMIN = PermissionService.Actor.admin("test");
    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot(null, null, null);
    private static final String TOOL = "mcp_docs_echo";

    @Inject
    McpRegistry registry;

    @Inject
    QlawToolProvider provider;

    @Inject
    ApprovalService approvals;

    @Inject
    ApprovalStore store;

    @Inject
    PermissionService permissions;

    @BeforeEach
    @AfterEach
    void clean() {
        registry.list().forEach(connection -> registry.remove(connection.id()));
        permissions.reset(ADMIN, ORIGIN);
        store.list().stream()
                .filter(request -> request.status() == ApprovalStatus.PENDING)
                .forEach(request -> approvals.deny(request.id(), "test-cleanup"));
    }

    private ApprovalStatus awaitSettled(String id) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        ApprovalStatus status = store.find(id).orElseThrow().status();
        while ((status == ApprovalStatus.APPROVED || status == ApprovalStatus.EXECUTING
                || status == ApprovalStatus.PENDING) && System.nanoTime() < deadline) {
            Thread.sleep(50);
            status = store.find(id).orElseThrow().status();
        }
        return status;
    }

    private static McpConnection http(String id, FakeMcpHttpServer server) {
        return new McpConnection(id, McpTransport.HTTP, true, server.url(), List.of(), Map.of(), Map.of(), null);
    }

    private String invokeRemoteTool(String value) {
        ToolProviderResult tools = provider.provideTools(null);
        return McpRegistryContractTest.executor(tools, TOOL).execute(
                ToolExecutionRequest.builder()
                        .id("mcp-call")
                        .name(TOOL)
                        .arguments("{\"value\":\"" + value + "\"}")
                        .build(),
                "mcp-approval-conv");
    }

    private ApprovalRequest latestPending() {
        return store.list().stream()
                .filter(request -> request.toolName().equals(TOOL) && request.status() == ApprovalStatus.PENDING)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void askedRemoteMcpToolPausesAndRunsOnceWhenOwnerApproves() throws Exception {
        try (var server = new FakeMcpHttpServer()) {
            registry.put(http("docs", server));
            permissions.set("external", "execute", "ask", ADMIN, ORIGIN);

            String held = invokeRemoteTool("hello");

            assertTrue(held.contains("NOT been executed"), held);
            assertEquals(0, server.count("tools/call"));
            ApprovalRequest pending = latestPending();

            ApprovalService.Decision first = approvals.approve(pending.id(), "owner");
            ApprovalService.Decision replay = approvals.approve(pending.id(), "owner");

            assertTrue(first.accepted(), first.message());
            assertFalse(replay.accepted(), replay.message());
            assertEquals(ApprovalStatus.EXECUTED, awaitSettled(pending.id()));
            assertEquals(1, server.count("tools/call"));
            assertEquals("hello", server.lastArguments.path("value").asString());
            ApprovalRequest settled = store.find(pending.id()).orElseThrow();
            assertTrue(settled.resultSummary().contains("echo:hello"), settled.resultSummary());
        }
    }

    @Test
    void denyingRemoteMcpToolNeverInvokesServer() throws Exception {
        try (var server = new FakeMcpHttpServer()) {
            registry.put(http("docs", server));
            permissions.setTool(TOOL, "ask", ADMIN, ORIGIN);

            String held = invokeRemoteTool("blocked");

            assertTrue(held.contains("NOT been executed"), held);
            assertEquals(0, server.count("tools/call"));
            ApprovalRequest pending = latestPending();

            ApprovalService.Decision denied = approvals.deny(pending.id(), "owner");
            ApprovalService.Decision late = approvals.approve(pending.id(), "owner");

            assertTrue(denied.accepted(), denied.message());
            assertFalse(late.accepted(), late.message());
            assertEquals(ApprovalStatus.DENIED, store.find(pending.id()).orElseThrow().status());
            assertEquals(0, server.count("tools/call"));
        }
    }

    @Test
    void disconnectedMcpServerFailsCleanlyOnApproval() throws Exception {
        ApprovalRequest pending;
        try (var server = new FakeMcpHttpServer()) {
            registry.put(http("docs", server));
            permissions.setTool(TOOL, "ask", ADMIN, ORIGIN);

            String held = invokeRemoteTool("after-close");

            assertTrue(held.contains("NOT been executed"), held);
            assertEquals(0, server.count("tools/call"));
            pending = latestPending();
        }

        ApprovalService.Decision decision = approvals.approve(pending.id(), "owner");

        assertTrue(decision.accepted(), decision.message());
        assertEquals(ApprovalStatus.FAILED, awaitSettled(pending.id()));
        ApprovalRequest settled = store.find(pending.id()).orElseThrow();
        assertFalse(settled.resultSummary().isBlank());
    }

    @Test
    void removedMcpConnectionFailsCleanlyOnApproval() throws Exception {
        try (var server = new FakeMcpHttpServer()) {
            registry.put(http("docs", server));
            permissions.setTool(TOOL, "ask", ADMIN, ORIGIN);

            invokeRemoteTool("after-remove");
            ApprovalRequest pending = latestPending();
            assertTrue(registry.remove("docs"));

            ApprovalService.Decision decision = approvals.approve(pending.id(), "owner");

            assertTrue(decision.accepted(), decision.message());
            assertEquals(ApprovalStatus.FAILED, awaitSettled(pending.id()));
            assertEquals(0, server.count("tools/call"));
            ApprovalRequest settled = store.find(pending.id()).orElseThrow();
            assertTrue(settled.resultSummary().contains("not registered"), settled.resultSummary());
        }
    }

    @Test
    void remoteMcpToolTurnedDenyBeforeApprovalFailsWithoutCallingServer() throws Exception {
        try (var server = new FakeMcpHttpServer()) {
            registry.put(http("docs", server));
            permissions.setTool(TOOL, "ask", ADMIN, ORIGIN);

            invokeRemoteTool("denied-later");
            ApprovalRequest pending = latestPending();
            permissions.setTool(TOOL, "deny", ADMIN, ORIGIN);

            assertTrue(provider.provideTools(null).tools().keySet().stream()
                    .noneMatch(spec -> spec.name().equals(TOOL)));

            ApprovalService.Decision decision = approvals.approve(pending.id(), "owner");

            assertTrue(decision.accepted(), decision.message());
            assertEquals(ApprovalStatus.FAILED, awaitSettled(pending.id()));
            assertEquals(0, server.count("tools/call"));
            ApprovalRequest settled = store.find(pending.id()).orElseThrow();
            assertTrue(settled.resultSummary().contains("denied by the permission policy"), settled.resultSummary());
        }
    }
}
