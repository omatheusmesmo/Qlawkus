package dev.omatheusmesmo.qlawkus.tools.websearch;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/** A configured endpoint that refuses connections is named as unreachable, with the action to take. */
@QuarkusTest
@TestProfile(WebSearchUnreachableTest.Profile.class)
class WebSearchUnreachableTest {
    @Inject
    @QlawTool
    WebSearchTool tool;

    @Test
    void aRefusedConnectionNamesTheUnreachableBackend() {
        try (WebSearchLogCapture logs = new WebSearchLogCapture();
                ToolCallOutcome scope = ToolCallOutcome.open()) {
            String output = tool.searchWeb("unreachable probe");

            assertTrue(output.contains("cannot be reached"), output);
            assertEquals(ToolOutcome.ERROR, scope.reported().orElseThrow());
            String line = logs.warnings().stream().map(WebSearchLogCapture.Line::message)
                    .filter(message -> message.startsWith("Web search failed")).findFirst().orElseThrow();
            assertTrue(line.contains("reachable"), line);
            assertTrue(line.startsWith("Web search failed: ConnectException. "), line);
            assertFalse(line.contains("unreachable probe"), line);
        }
    }

    public static class Profile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.web-search.enabled", "true",
                    "qlawkus.web-search.base-url", "http://127.0.0.1:" + closedPort());
        }

        private static int closedPort() {
            try (ServerSocket socket = new ServerSocket(0)) {
                return socket.getLocalPort();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
