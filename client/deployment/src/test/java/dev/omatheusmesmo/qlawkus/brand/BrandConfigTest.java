package dev.omatheusmesmo.qlawkus.brand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.config.BrandConfig;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;

class BrandConfigTest {

    @Test
    void defaultsAreTheKumquatPaletteAndTheBundledAvatar() {
        BrandConfig brand = brandConfig(Map.of());

        assertEquals("Qlawkus", brand.name());
        assertEquals("#F5821F", brand.accent());
        assertEquals("#43A35F", brand.positive());
        assertEquals("#C0392B", brand.attention());
        assertTrue(brand.avatar().isEmpty(), "an unset avatar means the bundled one");
        assertEquals("Your own agent, on your own machine.", brand.tagline());
    }

    @Test
    void everyTokenCanBeOverriddenByConfiguration() {
        BrandConfig brand = brandConfig(Map.of(
                "qlawkus.brand.name", "Acme Agent",
                "qlawkus.brand.accent", "#112233",
                "qlawkus.brand.positive", "#00AA00",
                "qlawkus.brand.attention", "#AA0000",
                "qlawkus.brand.avatar", "https://cdn.example.com/acme.png",
                "qlawkus.brand.tagline", "Acme assistant."));

        assertEquals("Acme Agent", brand.name());
        assertEquals("#112233", brand.accent());
        assertEquals("#00AA00", brand.positive());
        assertEquals("#AA0000", brand.attention());
        assertEquals("https://cdn.example.com/acme.png", brand.avatar().orElseThrow());
        assertEquals("Acme assistant.", brand.tagline());
    }

    private static BrandConfig brandConfig(Map<String, String> values) {
        SmallRyeConfig config = new SmallRyeConfigBuilder()
                .withMapping(BrandConfig.class)
                .withSources(new PropertiesConfigSource(values, "test", 300))
                .build();
        return config.getConfigMapping(BrandConfig.class);
    }
}
