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
     * - Part 1: base64url encoded user ID (18-19 digits, typically 24-27 chars when encoded)
     * - Part 2: base64url encoded timestamp
     * - Part 3: base64url encoded HMAC signature (typically 27 chars)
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
        return Pattern.matches("^[A-Za-z0-9_-]+$", parts[0])
                && Pattern.matches("^[A-Za-z0-9_-]+$", parts[1])
                && Pattern.matches("^[A-Za-z0-9_-]+$", parts[2])
                // Part 1 (user ID) should decode to ~18-19 digits
                && parts[0].length() >= 20 && parts[0].length() <= 30
                // Part 3 (signature) is typically 27 chars
                && parts[2].length() >= 20 && parts[2].length() <= 40;
    }
}
