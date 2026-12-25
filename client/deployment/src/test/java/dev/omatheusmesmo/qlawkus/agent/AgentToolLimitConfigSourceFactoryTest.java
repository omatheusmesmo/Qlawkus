package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import org.junit.jupiter.api.Test;

import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;

/**
 * Pins the sequential tool-call ceiling that the declarative messaging agent reads (#446). In
 * quarkus-langchain4j 2.0.0 (and CR1) that agent takes the limit from the deprecated executions key; the
 * round-trip replacement does not reach it, and MessagingTurnToolLimitTest fails when only that key is set.
 */
class AgentToolLimitConfigSourceFactoryTest {

    private static final String EXECUTIONS = "quarkus.langchain4j.ai-service.max-tool-executions";

    @Test
    void theCeilingIsPublishedAtTheSequentialToolLimit() {
        assertEquals("100", config(Map.of()).getConfigValue(EXECUTIONS).getValue());
    }

    @Test
    void anExplicitSettingOverridesTheCeiling() {
        assertEquals("7", config(Map.of(EXECUTIONS, "7")).getConfigValue(EXECUTIONS).getValue());
    }

    private static SmallRyeConfig config(Map<String, String> application) {
        return new SmallRyeConfigBuilder()
                .withSources(new AgentToolLimitConfigSourceFactory())
                .withSources(new PropertiesConfigSource(application, "application", 250))
                .build();
    }
}
