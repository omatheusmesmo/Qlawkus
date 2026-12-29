package dev.omatheusmesmo.qlawkus.config;

import java.time.Duration;
import java.util.Map;
import java.util.Set;

import io.quarkus.runtime.annotations.ConfigDocMapKey;
import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * Hides sensitive values from the model provider. Off by default: requests are then sent exactly as they are.
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.redaction")
public interface RedactionConfig {

    /**
     * Replaces the values the detectors find with placeholders such as {@code [CARD_7Q2KM4XA]} in every request to a
     * model provider: messages, tool results, retrieved memory and the text sent to be embedded.
     */
    @WithDefault("false")
    boolean enabled();

    /**
     * The built-in detectors in use. {@code card} finds payment card numbers, {@code token} finds API keys and access
     * tokens, {@code email} finds email addresses and {@code phone} finds international phone numbers.
     */
    @WithDefault("card,token")
    Set<BuiltIn> detectors();

    /**
     * Your own patterns, for national ids, customer numbers or internal codes. The key names the pattern and becomes
     * part of the placeholder: a letter followed by letters, digits or underscores. The value is a Java regular
     * expression.
     */
    @ConfigDocMapKey("name")
    Map<String, String> patterns();

    /**
     * Puts the real values back into what the model writes, so you read the address and not its placeholder.
     * With {@code false} the placeholder stays in the reply, and in the facts and journals written from it.
     */
    @WithDefault("true")
    boolean restoreInReplies();

    /**
     * The longest time the detectors may take on one request. A request that takes longer is not sent.
     */
    @WithDefault("500ms")
    Duration budget();

    enum BuiltIn {
        CARD,
        TOKEN,
        EMAIL,
        PHONE
    }
}
