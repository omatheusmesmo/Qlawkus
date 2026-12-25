package dev.omatheusmesmo.qlawkus.tools.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;

class McpApprovalSummaryTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void savingAConnectionNamesItAndNeverItsEndpointOrCredentials() throws Exception {
        ApprovalEffect effect = describe("configureMcpConnection",
                "{\"connection\":{\"id\":\"github\",\"url\":\"https://mcp.example/sse\","
                        + "\"credential\":\"SECRET-alias\"},\"confirm\":true}");

        assertEquals("Approve changing an MCP connection?", effect.title());
        assertEquals("Save the MCP connection \"github\"", effect.summary());
        assertEquals("Save", effect.approveLabel());
        assertEquals("Don't save", effect.denyLabel());
        assertFalse(effect.summary().contains("SECRET"));
        assertFalse(effect.summary().contains("mcp.example"));
    }

    @Test
    void aConnectionWithNoIdStillReadsAsASentence() throws Exception {
        assertEquals("Save an MCP connection", describe("configureMcpConnection", "{\"connection\":{}}").summary());
        assertEquals("Save an MCP connection", describe("configureMcpConnection", "{}").summary());
    }

    @Test
    void removingAConnectionOffersRemoveOrKeep() throws Exception {
        ApprovalEffect effect = describe("removeMcpConnection", "{\"id\":\"github\"}");

        assertEquals("Approve removing an MCP connection?", effect.title());
        assertEquals("Remove the MCP connection \"github\"", effect.summary());
        assertEquals("Remove", effect.approveLabel());
        assertEquals("Keep", effect.denyLabel());
    }

    @Test
    void aLongIdIsCut() throws Exception {
        ApprovalEffect effect = describe("removeMcpConnection", "{\"id\":\"" + "i".repeat(1000) + "\"}");

        assertTrue(effect.summary().length() < 140, effect.summary());
    }

    @Test
    void anotherToolIsNotDescribed() throws Exception {
        assertEquals(Optional.empty(), McpSummaries.TABLE.describe("listMcpConnections", JSON.readTree("{}")));
    }

    @Test
    void aPortugueseConversationReadsTheCardInPortuguese() throws Exception {
        assertPortuguese("configureMcpConnection", "{\"connection\":{\"id\":\"docs\"}}",
                new ApprovalEffect("Aprovar a mudança de uma conexão MCP?",
                        "Salvar a conexão MCP \"docs\"", "Salvar", "Não salvar"));
        assertPortuguese("removeMcpConnection", "{\"id\":\"docs\"}",
                new ApprovalEffect("Aprovar a remoção de uma conexão MCP?",
                        "Remover a conexão MCP \"docs\"", "Remover", "Manter"));
    }

    private static void assertPortuguese(String tool, String arguments, ApprovalEffect expected) throws Exception {
        assertEquals(expected, McpSummaries.TABLE.describe(tool, JSON.readTree(arguments), "pt").orElseThrow());
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return McpSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
