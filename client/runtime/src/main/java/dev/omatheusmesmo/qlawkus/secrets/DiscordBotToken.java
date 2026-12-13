package dev.omatheusmesmo.qlawkus.secrets;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * Validates the structural shape of a Discord bot token without calling Discord.
 * Bot tokens consist of three dot-separated segments where the first segment Base64-decodes to
 * the bot's numeric user ID (snowflake).
 */
public final class DiscordBotToken {

    public static final String BOT_TOKEN_PROPERTY = "qlawkus.messaging.discord.bot-token";

    private static final Pattern FIRST_SEGMENT_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{20,32}$");
    private static final Pattern MIDDLE_SEGMENT_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{4,16}$");
    private static final Pattern SIGNATURE_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{20,64}$");
    private static final Pattern SNOWFLAKE_DIGITS = Pattern.compile("^[0-9]{15,22}$");

    private DiscordBotToken() {
    }

    /** Returns {@code true} when {@code token} matches the shape of a Discord bot token. */
    public static boolean isValid(String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3) {
            return false;
        }
        String idSegment = parts[0];
        if (!FIRST_SEGMENT_PATTERN.matcher(idSegment).matches()
                || !MIDDLE_SEGMENT_PATTERN.matcher(parts[1]).matches()
                || !SIGNATURE_PATTERN.matcher(parts[2]).matches()) {
            return false;
        }
        return decodesToSnowflake(idSegment);
    }

    private static boolean decodesToSnowflake(String encoded) {
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.US_ASCII);
            if (!SNOWFLAKE_DIGITS.matcher(decoded).matches()) {
                return false;
            }
            Long.parseUnsignedLong(decoded);
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
