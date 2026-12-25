package dev.omatheusmesmo.qlawkus.config;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;

class CognitionConfigTest {

    private static final String SWITCH = "qlawkus.cognition.reconcile-at-start";

    @Test
    void hybridReconcilesUnlessExplicitlyDisabled() {
        var config = new SmallRyeConfigBuilder().withMapping(CognitionConfig.class)
                .withSources(new PropertiesConfigSource(Map.of(
                        "qlawkus.cognition.backend", "hybrid", SWITCH, "false"), "test", 400))
                .build();
        assertFalse(config.getConfigMapping(CognitionConfig.class).reconcileAtStart());
        assertTrue(new SmallRyeConfigBuilder().withMapping(CognitionConfig.class).build()
                .getConfigMapping(CognitionConfig.class).reconcileAtStart());
    }
}
