package dev.omatheusmesmo.qlawkus.tools.websearch;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/** Each failing backend answer names its cause and action in the WARN line and reaches the model as a failure. */
@QuarkusTest
@TestProfile(WebSearchFailureTest.Profile.class)
@QuarkusTestResource(value = WebSearchToolTest.SearchServer.class, restrictToAnnotatedClass = true)
class WebSearchFailureTest {
    @Inject
    @QlawTool
    WebSearchTool tool;

    @BeforeEach
    void healthyBackendBeforeEachTest() {
        WebSearchToolTest.SearchServer.status = 200;
        WebSearchToolTest.SearchServer.body = "{\"number_of_results\":0,\"results\":[]}";
        tool.searchWeb("warm up");
        WebSearchToolTest.SearchServer.calls.set(0);
    }

    @Test
    void aRateLimitedBackendNamesTheStatusAndTheAction() {
        WebSearchToolTest.SearchServer.status = 429;
        try (WebSearchLogCapture logs = new WebSearchLogCapture()) {
            String output = tool.searchWeb("rate limit probe");

            assertTrue(output.contains("unavailable"), output);
            String line = onlyWarning(logs);
            assertTrue(line.contains("Web search failed"), line);
            assertTrue(line.matches("Web search failed: \\w+, HTTP 429\\. .*"), line);
            assertTrue(line.contains("rate limiting"), line);
        }
    }

    @Test
    void aRejectedBackendPointsAtJsonOutputAndTheEndpoint() {
        WebSearchToolTest.SearchServer.status = 403;
        try (WebSearchLogCapture logs = new WebSearchLogCapture()) {
            tool.searchWeb("forbidden probe");

            String line = onlyWarning(logs);
            assertTrue(line.contains("HTTP 403"), line);
            assertTrue(line.contains("JSON output is enabled"), line);
            assertTrue(line.contains("qlawkus.web-search.base-url"), line);
        }
    }

    @Test
    void aServerErrorFallsBackToTheGenericFailureAction() {
        WebSearchToolTest.SearchServer.status = 503;
        try (WebSearchLogCapture logs = new WebSearchLogCapture()) {
            tool.searchWeb("server error probe");

            String line = onlyWarning(logs);
            assertTrue(line.contains("HTTP 503"), line);
            assertTrue(line.contains("Check the SearXNG instance"), line);
        }
    }

    @Test
    void theLogNeverCarriesTheQueryOrTheResponseBody() {
        WebSearchToolTest.SearchServer.status = 429;
        WebSearchToolTest.SearchServer.body = "backend-body-secret";
        try (WebSearchLogCapture logs = new WebSearchLogCapture()) {
            String output = tool.searchWeb("private-query-text");

            assertFalse(output.contains("backend-body-secret"), output);
            for (WebSearchLogCapture.Line line : logs.lines()) {
                assertFalse(line.message().contains("private-query-text"), line.message());
                assertFalse(line.message().contains("backend-body-secret"), line.message());
            }
        }
    }

    @Test
    void everyBackendFailureIsReportedAsAnErrorToTheCallInProgress() {
        WebSearchToolTest.SearchServer.status = 401;
        try (ToolCallOutcome scope = ToolCallOutcome.open()) {
            String output = tool.searchWeb("unauthorized probe");

            assertTrue(output.contains("Do not retry"), output);
            assertEquals(ToolOutcome.ERROR, scope.reported().orElseThrow());
        }
    }

    private static String onlyWarning(WebSearchLogCapture logs) {
        List<WebSearchLogCapture.Line> warnings = logs.warnings();
        assertEquals(1, warnings.size(), () -> "warnings=" + warnings);
        return warnings.get(0).message();
    }

    public static class Profile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of();
        }
    }
}
