package dev.omatheusmesmo.qlawkus.tools.brag;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.config.NamedDatasourceConfigSource;
import io.smallrye.config.ConfigSourceFactory;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;

/**
 * The brag datasource is named by the environment as {@code quarkus.datasource.brag.jdbc.url}, so every key
 * Qlawkus contributes for it must use the same unquoted form. A quoted map key beside it makes SmallRye warn
 * SRCFG01009 on every boot of the published image.
 */
class BragConfigFormTest {

    private static final String URL_KEY = "quarkus.datasource.brag.jdbc.url";
    private static final String URL = "jdbc:postgresql://db:5432/qlawkus_brag";

    @Test
    void theBragResourceContributesNoQuotedMapKey() throws IOException, URISyntaxException {
        Properties resource = bragResource();

        List<String> quoted = resource.stringPropertyNames().stream().filter(key -> key.contains("\"")).toList();

        assertEquals(List.of(), quoted);
    }

    @Test
    void aConfiguredUrlBringsNoAmbiguousMapKeyWarning() throws IOException, URISyntaxException {
        List<String> warnings = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()
                        && String.valueOf(record.getMessage()).contains("SRCFG01009")) {
                    warnings.add(record.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger root = Logger.getLogger("");
        root.addHandler(handler);
        try {
            ConfigSourceFactory bragDatasource = context -> NamedDatasourceConfigSource.sources(context, "brag");
            SmallRyeConfig config = new SmallRyeConfigBuilder()
                    .withProfile("prod")
                    .withSources(new PropertiesConfigSource(bragResourceAsMap(), "brag", 100))
                    .withSources(bragDatasource)
                    .withSources(new PropertiesConfigSource(Map.of(URL_KEY, URL), "environment", 300))
                    .build();

            assertEquals(URL, config.getConfigValue(URL_KEY).getValue());
            assertEquals("true", config.getConfigValue("quarkus.datasource.brag.active").getValue());
        } finally {
            root.removeHandler(handler);
        }

        assertEquals(List.of(), warnings);
    }

    private static Map<String, String> bragResourceAsMap() throws IOException, URISyntaxException {
        Properties resource = bragResource();
        Map<String, String> values = new HashMap<>();
        resource.stringPropertyNames().forEach(key -> values.put(key, resource.getProperty(key)));
        return values;
    }

    private static Properties bragResource() throws IOException, URISyntaxException {
        Path root = Path.of(BragDatasourceConfigSourceFactory.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI());
        Path file = root.resolve("META-INF/microprofile-config.properties");
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            properties.load(in);
        }
        return properties;
    }
}
