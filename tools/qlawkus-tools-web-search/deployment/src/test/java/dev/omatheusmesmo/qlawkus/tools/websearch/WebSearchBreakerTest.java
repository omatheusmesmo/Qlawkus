package dev.omatheusmesmo.qlawkus.tools.websearch;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/** Three failures in a row pause the backend: later searches fail fast and the pause is logged once. */
@QuarkusTest
@TestProfile(WebSearchBreakerTest.Profile.class)
@QuarkusTestResource(value = WebSearchToolTest.SearchServer.class, restrictToAnnotatedClass = true)
class WebSearchBreakerTest {
    @Inject
    @QlawTool
    WebSearchTool tool;

    @Test
    void repeatedFailuresPauseTheBackendAndThePauseIsLoggedOnce() {
        WebSearchToolTest.SearchServer.status = 503;
        WebSearchToolTest.SearchServer.calls.set(0);
        try (WebSearchLogCapture logs = new WebSearchLogCapture()) {
            for (int i = 0; i < 3; i++) {
                assertTrue(tool.searchWeb("failing " + i).contains("unavailable"));
            }
            assertEquals(3, WebSearchToolTest.SearchServer.calls.get());

            for (int i = 0; i < 2; i++) {
                try (ToolCallOutcome scope = ToolCallOutcome.open()) {
                    String output = tool.searchWeb("paused " + i);

                    assertTrue(output.contains("paused"), output);
                    assertEquals(ToolOutcome.ERROR, scope.reported().orElseThrow());
                }
            }

            assertEquals(3, WebSearchToolTest.SearchServer.calls.get(), "a paused backend must not be called");
            List<WebSearchLogCapture.Line> paused = logs.warnings().stream()
                    .filter(line -> line.message().contains("paused")).toList();
            assertEquals(1, paused.size(), () -> "pause lines=" + paused);
            assertEquals(3, logs.warnings().stream()
                    .filter(line -> line.message().startsWith("Web search failed")).count());
        }
    }

    public static class Profile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of();
        }
    }
}
