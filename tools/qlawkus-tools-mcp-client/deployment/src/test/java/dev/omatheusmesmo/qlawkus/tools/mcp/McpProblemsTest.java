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

    @Test
    void aDiscoveryFailureNamesItsStepAndTheTypeOfItsRootCause() {
        McpDiscoveryProgress progress = new McpDiscoveryProgress();
        progress.enter("tool listing");
        Exception cause = new IllegalStateException("wrapped", new ConnectException("refused for fixture-secret"));

        String line = McpProblems.explain("docs", McpDiscoveryFailure.of("docs", progress, cause));

        assertEquals("Failed during tool listing: IllegalStateException caused by ConnectException. "
                + "Check that MCP server docs is running and reachable.", line);
    }

    @Test
    void aFailedTokenRequestIsNamedEvenWhenTheTransportRaisedSomethingElse() {
        McpDiscoveryProgress progress = new McpDiscoveryProgress();
        progress.enter("initialization");
        progress.tokenFailed(new WebApplicationException("denied", 401));

        String line = McpProblems.explain("docs", McpDiscoveryFailure.of("docs", progress,
                new IllegalStateException("transport closed")));

        assertEquals("Failed during token request: WebApplicationException, HTTP 401. "
                + "Check the credentials of MCP server docs.", line);
    }

    @Test
    void aDiscoveryFailureNeverCarriesTheMessageOfItsCause() {
        McpDiscoveryProgress progress = new McpDiscoveryProgress();
        progress.enter("initialization");

        McpRegistryException failure = McpDiscoveryFailure.of("docs", progress,
                new IllegalStateException("Bearer fixture-secret-token"));

        assertEquals("MCP connection failed validation or discovery", failure.getMessage());
        assertEquals(null, failure.getCause());
    }
}
