package dev.omatheusmesmo.qlawkus.secrets;

import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.microprofile.config.spi.ConfigSource;
import org.jboss.logging.Logger;

import io.smallrye.config.ConfigSourceContext;
import io.smallrye.config.ConfigSourceFactory;
import io.smallrye.config.ConfigValue;
import io.smallrye.config.PropertiesConfigSource;

/**
 * Publishes the secrets in the {@code qlawkus.secrets} PKCS12 keystore as a config source ranked
 * above environment variables, so a stored secret is authoritative. The built-in SmallRye keystore
 * config source loads at a fixed ordinal of 100 (below {@code application.properties}, {@code .env}
 * and env vars) with no knob to raise it, which would let an env var shadow a stored secret. This
 * factory reads the keystore named by the {@code qlawkus.secrets.*} convention and republishes every
 * entry at {@code qlawkus.secrets.keystore-ordinal} (default 350, below only system properties).
 *
 * <p>
 * Each keystore alias is the configuration property it supplies; the secret value is the entry's
 * encoded bytes read as UTF-8 (how {@code keytool -importpass} stores it). The keystore is resolved
 * on the filesystem first, then the classpath. Resolution is lenient: an absent keystore contributes
 * nothing, so a fresh install still boots on its {@code .env}.
 */
public final class KeystoreSecretConfigSourceFactory implements ConfigSourceFactory {

    private static final String PATH = "qlawkus.secrets.keystore-path";
    private static final String PASSWORD = "qlawkus.secrets.keystore-password";
    private static final String ORDINAL = "qlawkus.secrets.keystore-ordinal";
    private static final int DEFAULT_ORDINAL = 350;
    private static final String NAME = "QlawkusKeystoreSecrets";
    private static final Logger LOG = Logger.getLogger(KeystoreSecretConfigSourceFactory.class);
    private static final Pattern QUOTED_DATASOURCE = Pattern
            .compile("(quarkus\\.(?:datasource|flyway|hibernate-orm))\\.\"([a-z0-9]+)\"(\\..*)?");

    /** Whether a config source with this name is the keystore. The source wraps {@link #NAME} in text of its own. */
    public static boolean isKeystore(String sourceName) {
        return sourceName != null && sourceName.contains(NAME);
    }

    @Override
    public Iterable<ConfigSource> getConfigSources(ConfigSourceContext context) {
        Map<String, String> secrets = storedSecrets(context);
        if (secrets.isEmpty()) {
            return List.of();
        }
        return List.of(new PropertiesConfigSource(secrets, NAME, ordinal(context)));
    }

    /**
     * Wraps {@code context} so a factory that derives configuration from other values sees what the
     * keystore holds, at the keystore's ordinal. SmallRye hands a factory only the sources that exist
     * before any factory runs, never another factory's output, so without this a value stored through
     * the console (the provider kind, the model key) is invisible to the factory that builds the
     * embedding model from it.
     */
    public static ConfigSourceContext withStoredSecrets(ConfigSourceContext context) {
        Map<String, String> secrets = storedSecrets(context);
        if (secrets.isEmpty()) {
            return context;
        }
        return new StoredSecretsContext(context, secrets, ordinal(context));
    }

    private static Map<String, String> storedSecrets(ConfigSourceContext context) {
        String path = value(context, PATH);
        if (path == null || path.isBlank()) {
            path = defaultKeystorePath();
        }
        URL location = resolve(path);
        if (location == null) {
            return Map.of();
        }
        return readFor(path, value(context, PASSWORD), location);
    }

    private record StoredSecretsContext(ConfigSourceContext delegate, Map<String, String> secrets, int ordinal)
            implements
                ConfigSourceContext {

        @Override
        public ConfigValue getValue(String name) {
            String stored = secrets.get(name);
            if (stored == null) {
                return delegate.getValue(name);
            }
            return ConfigValue.builder()
                    .withName(name)
                    .withValue(stored)
                    .withConfigSourceName(NAME)
                    .withConfigSourceOrdinal(ordinal)
                    .build();
        }

        @Override
        public Iterator<String> iterateNames() {
            TreeSet<String> names = new TreeSet<>(secrets.keySet());
            delegate.iterateNames().forEachRemaining(names::add);
            return names.iterator();
        }

        @Override
        public List<String> getProfiles() {
            return delegate.getProfiles();
        }

        @Override
        public List<ConfigSource> getConfigSources() {
            return delegate.getConfigSources();
        }
    }

    /**
     * Reads the keystore at {@code path}, unlocked by {@code configuredPassword} or, when that is blank,
     * by the generated password file beside it. An absent keystore reads as empty.
     */
    static Map<String, String> readFor(String path, String configuredPassword) {
        URL location = resolve(path);
        return location == null ? Map.of() : readFor(path, configuredPassword, location);
    }

    private static Map<String, String> readFor(String path, String configuredPassword, URL location) {
        char[] secret = configuredPassword != null && !configuredPassword.isBlank()
                ? configuredPassword.toCharArray()
                : KeystorePasswordFile.read(KeystoreSecrets.resolve(path)).orElse(new char[0]);
        Map<String, String> stored = KeystoreSecrets.readAll(location, secret);
        MappedConfigNames mapped = MappedConfigNames.classpath();
        Map<String, String> usable = new LinkedHashMap<>();
        Map<String, String> renamed = new LinkedHashMap<>();
        stored.forEach((alias, value) -> {
            if (mapped.rejects(alias)) {
                if (!SecretPropertyCatalog.isSecret(alias)) {
                    LOG.warnf("The keystore entry '%s' is not a property of this agent and is not used. "
                            + "Remove it with keytool -delete, or check the name for a typo.", alias);
                }
                return;
            }
            String plain = unquotedDatasourceName(alias);
            (plain.equals(alias) ? usable : renamed).put(plain, value);
        });
        renamed.forEach(usable::putIfAbsent);
        return usable;
    }

    /**
     * The alias with the quotes dropped from a datasource name that needs none. The extensions and
     * {@code NamedDatasourceConfigSource} spell {@code brag} plain, and SmallRye warns SRCFG01009 at every boot
     * when the same map key also exists quoted, then keeps only one spelling's values. A name with a hyphen,
     * such as {@code google-auth}, keeps the quotes Quarkus requires for it.
     */
    private static String unquotedDatasourceName(String alias) {
        Matcher quoted = QUOTED_DATASOURCE.matcher(alias);
        return quoted.matches() ? quoted.group(1) + "." + quoted.group(2) + Objects.requireNonNullElse(quoted.group(3), "")
                : alias;
    }

    private static URL resolve(String path) {
        try {
            Path file = KeystoreSecrets.resolve(path);
            if (Files.isRegularFile(file)) {
                return file.toUri().toURL();
            }
        } catch (Exception ignored) {
        }
        return Thread.currentThread().getContextClassLoader().getResource(path);
    }

    private static int ordinal(ConfigSourceContext context) {
        String configured = value(context, ORDINAL);
        if (configured == null || configured.isBlank()) {
            return DEFAULT_ORDINAL;
        }
        return Integer.parseInt(configured.trim());
    }

    private static String value(ConfigSourceContext context, String name) {
        ConfigValue value = context.getValue(name);
        return value == null ? null : value.getValue();
    }

    private static String defaultKeystorePath() {
        return System.getProperty("user.home") + "/.qlawkus/secrets.p12";
    }
}
