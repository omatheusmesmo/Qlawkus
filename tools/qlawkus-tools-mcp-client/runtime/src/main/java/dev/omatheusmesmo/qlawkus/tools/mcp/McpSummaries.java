package dev.omatheusmesmo.qlawkus.tools.mcp;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How the gated MCP management calls read on an approval card. Endpoints and credentials are never part of it. */
final class McpSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("configureMcpConnection", args -> {
                String id = ApprovalText.text(args.path("connection"), "id");
                return new ApprovalEffect("Approve changing an MCP connection?",
                        id.isEmpty() ? "Save an MCP connection"
                                : "Save the MCP connection \"" + ApprovalText.clip(id) + "\"",
                        "Save",
                        "Don't save");
            })
            .tool("removeMcpConnection", args -> new ApprovalEffect("Approve removing an MCP connection?",
                    "Remove the MCP connection " + ApprovalText.quoted(args, "id", "an MCP connection"), "Remove",
                    "Keep"))
            .build();

    private McpSummaries() {
    }
}
