package dev.omatheusmesmo.qlawkus.brand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.config.BrandConfig;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;

class BrandTokensTest {

    @Test
    void resolvesTheDefaultTokens() {
        BrandTokens tokens = BrandTokens.of(brandConfig(Map.of()));

        assertEquals("#F5821F", tokens.accent());
        assertEquals("#43A35F", tokens.positive());
        assertEquals("#C0392B", tokens.attention());
        assertTrue(tokens.avatar().isEmpty());
    }

    @Test
    void normalisesColoursToUpperCase() {
        BrandTokens tokens = BrandTokens.of(brandConfig(Map.of(
                "qlawkus.brand.accent", "#f5821f",
                "qlawkus.brand.positive", "#aBcDeF",
                "qlawkus.brand.attention", "#c0392b")));

        assertEquals("#F5821F", tokens.accent());
        assertEquals("#ABCDEF", tokens.positive());
        assertEquals("#C0392B", tokens.attention());
    }

    @ParameterizedTest
    @ValueSource(strings = { "F5821F", "#F582", "#F5821G", "#F5821FF", "orange", "#F5821F " })
    void refusesAColourThatIsNotRrggbbAndNamesTheKey(String value) {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> BrandTokens.of(brandConfig(Map.of("qlawkus.brand.accent", value))));

        assertTrue(thrown.getMessage().contains("qlawkus.brand.accent"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("#RRGGBB"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains(value), thrown.getMessage());
    }

    @Test
    void refusesAnInvalidAttentionColour() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> BrandTokens.of(brandConfig(Map.of("qlawkus.brand.attention", "#GGGGGG"))));

        assertTrue(thrown.getMessage().contains("qlawkus.brand.attention"), thrown.getMessage());
    }

    private static BrandConfig brandConfig(Map<String, String> values) {
        SmallRyeConfig config = new SmallRyeConfigBuilder()
                .withMapping(BrandConfig.class)
                .withSources(new PropertiesConfigSource(values, "test", 300))
                .build();
        return config.getConfigMapping(BrandConfig.class);
    }
}
