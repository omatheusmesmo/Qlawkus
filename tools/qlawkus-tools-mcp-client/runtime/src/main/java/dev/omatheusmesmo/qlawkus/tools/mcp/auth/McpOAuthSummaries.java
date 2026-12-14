package dev.omatheusmesmo.qlawkus.tools.mcp.auth;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How a gated MCP authorization removal reads on an approval card. */
final class McpOAuthSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("disconnectMcpAuthorization", args -> new ApprovalEffect("Approve disconnecting an MCP server?",
                    "Disconnect " + ApprovalText.quoted(args, "id", "an MCP connection"), "Disconnect", "Keep"))
            .build();

    private McpOAuthSummaries() {
    }
}
