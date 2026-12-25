package dev.omatheusmesmo.qlawkus.tools.websearch;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/** The extension can be shipped without provisioning any search service or credential. */
@QuarkusTest
@TestProfile(WebSearchDisabledTest.Profile.class)
class WebSearchDisabledTest {
    @Inject
    @QlawTool
    WebSearchTool tool;
    @Inject
    WebSearchConfig config;

    @Test
    void bootsWithNoEndpointAndSearchDisabled() {
        assertTrue(config.baseUrl().isEmpty());
        assertTrue(tool.searchWeb("test").contains("enabled=false"));
    }

    @Test
    void aDisabledSearchReportsItselfAsRefusedToTheCallInProgress() {
        try (ToolCallOutcome scope = ToolCallOutcome.open()) {
            assertTrue(tool.searchWeb("test").contains("enabled=false"));

            assertEquals(ToolOutcome.REFUSED, scope.reported().orElseThrow());
        }
    }

    public static class Profile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.web-search.enabled", "false");
        }
    }
}
