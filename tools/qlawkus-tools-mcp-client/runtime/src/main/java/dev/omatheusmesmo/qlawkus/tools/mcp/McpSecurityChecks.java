package dev.omatheusmesmo.qlawkus.tools.mcp;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.ops.security.SecurityCheck;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityChecks;

/** What the agent may connect to, and whether the owner sees a new connection first. */
@ApplicationScoped
public class McpSecurityChecks implements SecurityChecks {

    private final McpConfig config;

    @Inject
    public McpSecurityChecks(McpConfig config) {
        this.config = config;
    }

    @Override
    public List<SecurityCheck> checks() {
        return List.of(
                new SecurityCheck("mcp-configure-unreviewed", SecurityCheck.Level.HIGH,
                        "The agent adds and changes MCP connections without showing them to you.",
                        "Set qlawkus.mcp.approval-mode=hitl",
                        List.of("qlawkus.mcp.approval-mode"),
                        () -> SecurityCheck.when(config.approvalMode() == McpConfig.ApprovalMode.YOLO,
                                "approval-mode=yolo")),
                new SecurityCheck("mcp-private-endpoints", SecurityCheck.Level.MEDIUM,
                        "An MCP connection can reach services on your own network.",
                        "Set qlawkus.mcp.allow-private-endpoints=false, unless you run an MCP server on a private address",
                        List.of("qlawkus.mcp.allow-private-endpoints"),
                        () -> SecurityCheck.when(config.allowPrivateEndpoints(), "allow-private-endpoints=true")));
    }
}
