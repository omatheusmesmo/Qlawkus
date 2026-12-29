package dev.omatheusmesmo.qlawkus.tools.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.quarkus.runtime.configuration.DurationConverter;
import io.smallrye.config.SmallRyeConfigBuilder;

class McpSecurityChecksTest {

    @Test
    void theDefaultsRaiseNothing() {
        assertEquals(List.of(), found(Map.of()));
    }

    @Test
    void connectingWithoutAskingAndReachingTheOwnersNetworkAreFindings() {
        assertEquals(List.of("mcp-configure-unreviewed: approval-mode=yolo"),
                found(Map.of("qlawkus.mcp.approval-mode", "yolo")));
        assertEquals(List.of("mcp-private-endpoints: allow-private-endpoints=true"),
                found(Map.of("qlawkus.mcp.allow-private-endpoints", "true")));
    }

    private static List<String> found(Map<String, String> settings) {
        McpConfig config = new SmallRyeConfigBuilder().withMapping(McpConfig.class)
                .withConverter(Duration.class, 100, new DurationConverter())
                .withDefaultValues(settings).build().getConfigMapping(McpConfig.class);
        return new McpSecurityChecks(config).checks().stream()
                .flatMap(check -> check.finding().get().map(found -> check.id() + ": " + found).stream()).toList();
    }
}
