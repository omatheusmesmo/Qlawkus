package dev.omatheusmesmo.qlawkus.tools.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.ConnectException;
import java.net.UnknownHostException;

import jakarta.ws.rs.WebApplicationException;

import org.junit.jupiter.api.Test;

import dev.langchain4j.exception.HttpException;

class McpProblemsTest {

    @Test
    void aRejectedCredentialNamesTheServersCredentials() {
        assertEquals("WebApplicationException, HTTP 401. Check the credentials of MCP server docs.",
                McpProblems.explain("docs", new WebApplicationException("rejected", 401)));
    }

    @Test
    void aForbiddenServerNamesTheServersCredentialsToo() {
        assertEquals("HttpException, HTTP 403. Check the credentials of MCP server docs.",
                McpProblems.explain("docs", new HttpException(403, "Forbidden")));
    }

    @Test
    void aRefusedConnectionNamesTheServerAsRunningAndReachable() {
        assertEquals("ConnectException. Check that MCP server docs is running and reachable.",
                McpProblems.explain("docs", new ConnectException("Connection refused")));
    }

    @Test
    void anUnknownHostNamesTheServerAsRunningAndReachable() {
        assertEquals("IllegalStateException. Check that MCP server docs is running and reachable.",
                McpProblems.explain("docs", new IllegalStateException(new UnknownHostException("mcp.example.invalid"))));
    }

    @Test
    void aFailureWithNoKnownCauseEndsWithItsCause() {
        assertEquals("IllegalStateException.", McpProblems.explain("docs", new IllegalStateException("opaque")));
    }
}
