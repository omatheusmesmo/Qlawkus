package dev.omatheusmesmo.qlawkus.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.config.metadata.ConfigMetadataIndex;
import io.quarkus.runtime.configuration.DurationConverter;
import io.smallrye.config.ConfigValidationException;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;
import tools.jackson.databind.json.JsonMapper;

class RuntimeOverrideStaleKeyTest {

    private static final String REMOVED = "qlawkus.shell.removed-in-this-release";
    private static final String KNOWN = "qlawkus.shell.git-email";

    @TempDir
    Path directory;

    @Test
    void anOverrideKeyThatNoLongerExistsDoesNotStopTheConfigFromBuilding() throws IOException {
        Path file = overrideWith(REMOVED + ": 5000\n" + KNOWN + ": owner@example.org\n");

        SmallRyeConfig config = build(file, Map.of());

        assertEquals("owner@example.org", config.getConfigValue(KNOWN).getValue());
        assertNull(config.getConfigValue(REMOVED).getValue());
    }

    @Test
    void theSameKeyFromAnotherSourceStillStopsTheConfig() throws IOException {
        Path file = overrideWith(KNOWN + ": owner@example.org\n");

        assertThrows(ConfigValidationException.class, () -> build(file, Map.of(REMOVED, "5000")));
    }

    @Test
    void theWriterListsTheKeysTheReleaseNoLongerKnows() throws IOException {
        Path file = overrideWith(REMOVED + ": 5000\n" + KNOWN + ": owner@example.org\n");

        assertEquals(List.of(REMOVED), writerFor(file).stale());
    }

    @Test
    void savingAToggleRewritesTheFileWithoutTheStaleKeys() throws IOException {
        Path file = overrideWith(REMOVED + ": 5000\n");
        RuntimeToggleWriter writer = writerFor(file);

        writer.setToggle("qlawkus.memory-curation.enabled", "false");

        assertEquals(Map.of("qlawkus.memory-curation.enabled", "false"), writer.all());
        assertEquals(List.of(), writer.stale());
    }

    private Path overrideWith(String yaml) throws IOException {
        return Files.writeString(directory.resolve("agent.runtime.yml"), yaml);
    }

    private static SmallRyeConfig build(Path override, Map<String, String> application) {
        Map<String, String> values = new HashMap<>(application);
        values.put("qlawkus.runtime.override-path", override.toString());
        return new SmallRyeConfigBuilder()
                .withConverter(Duration.class, 100, new DurationConverter())
                .withMapping(ShellConfig.class)
                .withSources(new RuntimeToggleConfigSourceFactory())
                .withSources(new PropertiesConfigSource(values, "application", 250))
                .build();
    }

    private static RuntimeToggleWriter writerFor(Path override) {
        return new RuntimeToggleWriter(new RuntimeToggleConfig() {
            @Override
            public boolean enabled() {
                return true;
            }

            @Override
            public String manifest() {
                return "qlawkus/agent.yml";
            }

            @Override
            public String overridePath() {
                return override.toString();
            }

            @Override
            public int bakedOrdinal() {
                return 250;
            }

            @Override
            public int overrideOrdinal() {
                return 290;
            }
        }, new ConfigMetadataIndex(JsonMapper.builder().build()));
    }
}
