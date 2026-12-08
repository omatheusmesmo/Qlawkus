package dev.omatheusmesmo.qlawkus.tools.websearch;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/** A missing endpoint is a configuration problem on every call; it must never pause a backend that was not reached. */
@QuarkusTest
@TestProfile(WebSearchUnconfiguredTest.Profile.class)
class WebSearchUnconfiguredTest {
    @Inject
    @QlawTool
    WebSearchTool tool;

    @Test
    void repeatedCallsWithNoEndpointEachFailWithTheSettingNamedAndNeverPause() {
        try (WebSearchLogCapture logs = new WebSearchLogCapture()) {
            for (int i = 0; i < 5; i++) {
                assertTrue(tool.searchWeb("unconfigured " + i).contains("qlawkus.web-search.base-url"));
            }

            assertEquals(5, logs.warnings().size(), () -> "warnings=" + logs.warnings());
            assertTrue(logs.warnings().stream().allMatch(line -> line.message().startsWith("Web search failed: "
                    + "WebSearchUnconfiguredException.")), () -> "warnings=" + logs.warnings());
            assertTrue(logs.warnings().stream().noneMatch(line -> line.message().contains("paused")));
        }
    }

    public static class Profile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of();
        }
    }
}
