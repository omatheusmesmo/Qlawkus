package dev.omatheusmesmo.qlawkus.brand;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import dev.omatheusmesmo.qlawkus.config.BrandConfig;

/**
 * The resolved brand tokens. Built once from {@link BrandConfig}; a colour that is not {@code #RRGGBB} is
 * refused here, and the startup observer builds this record, so the agent does not start with it.
 */
public record BrandTokens(String name, String accent, String positive, String attention, Optional<String> avatar,
        String tagline) {

    public static final String BUNDLED_AVATAR = "META-INF/qlawkus/qlawkus-avatar.png";

    private static final Pattern COLOUR = Pattern.compile("#[0-9A-Fa-f]{6}");

    public static BrandTokens of(BrandConfig config) {
        return new BrandTokens(
                config.name(),
                colour("qlawkus.brand.accent", config.accent()),
                colour("qlawkus.brand.positive", config.positive()),
                colour("qlawkus.brand.attention", config.attention()),
                config.avatar(),
                config.tagline());
    }

    private static String colour(String key, String value) {
        if (value == null || !COLOUR.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    key + " must be a colour written as #RRGGBB, for example #F5821F; got \"" + value + "\"");
        }
        return value.toUpperCase(Locale.ROOT);
    }
}
