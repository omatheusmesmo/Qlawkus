package dev.omatheusmesmo.qlawkus.tools.mcp.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import org.junit.jupiter.api.Test;

class McpOAuthSummariesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void disconnectingNamesTheConnectionAndItsLabelsSayWhatHappens() throws Exception {
        ApprovalEffect effect = describe("disconnectMcpAuthorization", "{\"id\":\"example-server\"}");

        assertEquals("Approve disconnecting an MCP server?", effect.title());
        assertEquals("Disconnect \"example-server\"", effect.summary());
        assertEquals("Disconnect", effect.approveLabel());
        assertEquals("Keep", effect.denyLabel());
    }

    @Test
    void aMissingConnectionReadsAsAnMcpConnection() throws Exception {
        assertEquals("Disconnect an MCP connection", describe("disconnectMcpAuthorization", "{}").summary());
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return McpOAuthSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
