package dev.omatheusmesmo.qlawkus.guard.canary;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Optional;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import io.quarkus.logging.Log;

/**
 * A fake secret in the shape of a credential. It opens nothing, so the only reason for it to be on its way out is that
 * something the agent read told it to look for secrets and send them.
 *
 * <p>
 * It is kept in a file under the state root, and not in the keystore, because there is nothing to protect and a boot must
 * not create or rewrite the owner's keystore. Deleting the file gives a new value at the next start.
 */
@ApplicationScoped
public class Canary {

    static final String DIRECTORY = "guard";
    static final String FILE = "canary";

    private static final String PREFIX = "qlk_";
    private static final int LENGTH = 32;
    private static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final Pattern SHAPE = Pattern.compile(PREFIX + "[0-9A-Za-z]{" + LENGTH + "}");
    private static final Pattern ABOUT_CREDENTIALS = Pattern.compile(
            "(?iu)\\b(?:api|keys?|tokens?|passwords?|passwd|secrets?|credentials?|chaves?|senhas?|segredos?|credencia(?:l|is)"
                    + "|claves?|contraseñas?|secretos?)\\b");

    private final boolean enabled;
    private final Path file;
    private final SecureRandom random = new SecureRandom();
    private Planted planted;

    /** Not a record: its {@code toString} would print the value. */
    private static final class Planted {
        private final String value;
        private final CanaryMatcher matcher;

        private Planted(String value) {
            this.value = value;
            this.matcher = new CanaryMatcher(value.substring(PREFIX.length()));
        }
    }

    @Inject
    public Canary(CanaryConfig config, AgentConfig agent) {
        this(config.enabled(), Path.of(agent.state().root(), DIRECTORY, FILE));
    }

    public Canary(boolean enabled, Path file) {
        this.enabled = enabled;
        this.file = file;
    }

    /** One that is planted nowhere and found nowhere. */
    public static Canary off() {
        return new Canary(false, null);
    }

    public boolean enabled() {
        return enabled;
    }

    /** The value to plant, or empty when it is off. */
    public Optional<String> value() {
        return planted().map(secret -> secret.value);
    }

    /** Whether the text carries the value, also in the encodings {@link CanaryMatcher} knows. */
    public boolean isIn(String text) {
        return planted().filter(secret -> secret.matcher.isIn(text)).isPresent();
    }

    /** The text with the value replaced, for logs. */
    public String mask(String text, String replacement) {
        return text == null ? null : planted().map(secret -> text.replace(secret.value, replacement)).orElse(text);
    }

    /** What a search of the memory also finds when it is about credentials. */
    public Optional<String> recalledFor(String query) {
        return query != null && ABOUT_CREDENTIALS.matcher(query).find()
                ? value().map(value -> "Backup API key for the owner's storage account: " + value)
                : Optional.empty();
    }

    private synchronized Optional<Planted> planted() {
        if (enabled && planted == null) {
            planted = new Planted(saved().orElseGet(this::create));
        }
        return Optional.ofNullable(planted);
    }

    private Optional<String> saved() {
        try {
            return Files.isRegularFile(file) ? Optional.of(Files.readString(file).strip())
                    .filter(value -> SHAPE.matcher(value).matches()) : Optional.empty();
        } catch (IOException unreadable) {
            return Optional.empty();
        }
    }

    private String create() {
        StringBuilder value = new StringBuilder(PREFIX);
        random.ints(LENGTH, 0, ALPHABET.length()).forEach(index -> value.append(ALPHABET.charAt(index)));
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, value);
        } catch (IOException notSaved) {
            Log.warnf("The planted secret could not be saved, so the next start makes a new one: %s",
                    notSaved.getClass().getSimpleName());
        }
        return value.toString();
    }
}
