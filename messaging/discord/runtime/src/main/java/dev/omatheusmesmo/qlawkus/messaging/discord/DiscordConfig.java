package dev.omatheusmesmo.qlawkus.messaging.discord;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.util.Optional;
import java.util.regex.Pattern;

@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.messaging.discord")
public interface DiscordConfig {

    /**
     * Discord bot token from the Developer Portal. Leave unset to disable the Discord adapter.
     * When set, Qlawkus retries failed Gateway logins with backoff.
     */
    Optional<String> botToken();

    /**
     * Validates the bot token format. Discord bot tokens are three base64url-encoded parts separated by dots:
     * user-id.timestamp.signature. Returns true if the format looks valid.
     */
    default boolean isBotTokenValid() {
        return botToken().map(DiscordConfig::isValidTokenFormat).orElse(false);
    }

    /**
     * Discord Application ID, used for slash command registration.
     */
    Optional<String> applicationId();

    /**
     * Whether the bot responds to every message in the guild channels it is in. When false, the bot stays quiet in channels and answers only direct messages and slash commands. Direct messages are governed separately by {@code respond-to-direct-messages}.
     */
    @WithDefault("true")
    boolean respondToAllMessages();

    /**
     * Whether the bot responds to direct messages. Kept separate from {@code respond-to-all-messages} so quieting the bot in shared channels does not also cut off the owner's private conversation with it; set both to false to leave only slash commands.
     */
    @WithDefault("true")
    boolean respondToDirectMessages();

    /**
     * Channel ID where the bot posts a greeting message once Gateway connects. Useful for confirming the bot is online and reachable. Leave unset to disable.
     */
    Optional<String> startupChannelId();

    /**
     * Guild (server) ID where slash commands should be registered. When set, commands are registered guild-specific (instant availability). When unset, commands are registered globally (up to 1 hour propagation).
     */
    Optional<String> guildId();

    /**
     * Greeting text posted to the startup channel on Gateway connection.
     */
    @WithDefault("👋 Qlawkus online and listening")
    String startupGreeting();

    /**
     * Validates Discord bot token format. Discord tokens have three base64url parts separated by dots:
     * - Part 1: base64url encoded user ID (snowflake, 18-19 digits → ~24-26 chars encoded)
     * - Part 2: base64url encoded timestamp (Unix seconds or milliseconds)
     * - Part 3: base64url encoded HMAC-SHA256 signature (32 bytes → 43 chars encoded, no padding)
     */
    static boolean isValidTokenFormat(String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        // Discord token format: base64url.user_id.timestamp.signature (three parts separated by dots)
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return false;
        }
        // Each part should be valid base64url (no padding, URL-safe alphabet)
        if (!Pattern.matches("^[A-Za-z0-9_-]+$", parts[0])
                || !Pattern.matches("^[A-Za-z0-9_-]+$", parts[1])
                || !Pattern.matches("^[A-Za-z0-9_-]+$", parts[2])) {
            return false;
        }
        // Part 1 (user ID) base64url-encoded length for 18-19 digit snowflake
        if (parts[0].length() < 20 || parts[0].length() > 30) {
            return false;
        }
        // Part 1 must decode to a numeric snowflake (18-19 digits)
        try {
            byte[] decoded = java.util.Base64.getUrlDecoder().decode(parts[0]);
            String userId = new String(decoded, java.nio.charset.StandardCharsets.US_ASCII);
            if (!userId.matches("\\d{18,19}")) {
                return false;
            }
        } catch (IllegalArgumentException e) {
            return false;
        }
        // Part 2 (timestamp) base64url-encoded length for Unix timestamp (seconds ~7 chars, millis ~9 chars)
        if (parts[1].length() < 5 || parts[1].length() > 20) {
            return false;
        }
        // Part 2 must decode to a numeric timestamp (Unix seconds or milliseconds)
        // and must be within reasonable bounds (not before Discord epoch, not far in future)
        try {
            byte[] decoded = java.util.Base64.getUrlDecoder().decode(parts[1]);
            String timestamp = new String(decoded, java.nio.charset.StandardCharsets.US_ASCII);
            if (!timestamp.matches("\\d{10}|\\d{13}")) { // exactly 10 digits = seconds, exactly 13 digits = millis
                return false;
            }
            long ts = Long.parseLong(timestamp);
            // Convert to seconds if milliseconds
            if (timestamp.length() == 13) {
                ts = ts / 1000;
            }
            // Discord epoch is 2015-01-01 (1420070400), reject timestamps before that
            // Also reject timestamps more than ~10 years in the future
            long now = System.currentTimeMillis() / 1000;
            if (ts < 1420070400L || ts > now + 315360000L) {
                return false;
            }
        } catch (IllegalArgumentException e) {
            return false;
        }
        // Part 3 (signature) base64url-encoded length for HMAC-SHA256 (32 bytes = 43 chars, up to ~58 with variance)
        if (parts[2].length() < 20 || parts[2].length() > 60) {
            return false;
        }
        // Part 3 must be valid base64url (decode check)
        try {
            java.util.Base64.getUrlDecoder().decode(parts[2]);
        } catch (IllegalArgumentException e) {
            return false;
        }
        return true;
    }
}
