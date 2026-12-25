package dev.omatheusmesmo.qlawkus.console.auth;

import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import javax.crypto.KeyGenerator;

import org.eclipse.microprofile.config.spi.ConfigSource;

import io.smallrye.config.ConfigSourceContext;
import io.smallrye.config.ConfigSourceFactory;
import io.smallrye.config.ConfigValue;
import io.smallrye.config.common.AbstractConfigSource;

/**
 * Enables Quarkus form authentication for the console when {@code quarkus-oidc} is not active, and
 * supplies an ephemeral AES session encryption key when the operator has not configured
 * {@code quarkus.http.encryption-key} so Quarkus never logs a generated key at boot.
 */
public class ConsoleAuthConfigSourceFactory implements ConfigSourceFactory {

    private static final int ORDINAL = 90;
    private static final int ENCRYPTION_KEY_BITS = 256;
    private static final String OIDC_MARKER_CLASS = "io.quarkus.oidc.OidcTenantConfig";
    private static final String OIDC_ENABLED_PROP = "quarkus.oidc.enabled";
    private static final String FORM_AUTH_PROP = "quarkus.http.auth.form.enabled";
    private static final String ENCRYPTION_KEY_PROP = "quarkus.http.auth.session.encryption-key";

    @Override
    public Iterable<ConfigSource> getConfigSources(ConfigSourceContext context) {
        if (isOidcActive(context)) {
            return Collections.emptyList();
        }
        Map<String, String> values = new HashMap<>();
        values.put(FORM_AUTH_PROP, "true");
        ConfigValue existingKey = context.getValue(ENCRYPTION_KEY_PROP);
        if (existingKey == null || existingKey.getValue() == null || existingKey.getValue().isBlank()) {
            values.put(ENCRYPTION_KEY_PROP, generateEphemeralKey());
        }
        return Collections.singletonList(new ConsoleAuthConfigSource(values));
    }

    private static boolean isOidcActive(ConfigSourceContext context) {
        if (!isOidcOnClasspath()) {
            return false;
        }
        ConfigValue enabled = context.getValue(OIDC_ENABLED_PROP);
        return enabled == null || enabled.getValue() == null || !"false".equalsIgnoreCase(enabled.getValue());
    }

    private static boolean isOidcOnClasspath() {
        try {
            Class.forName(OIDC_MARKER_CLASS, false, Thread.currentThread().getContextClassLoader());
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }

    private static String generateEphemeralKey() {
        try {
            KeyGenerator generator = KeyGenerator.getInstance("AES");
            generator.init(ENCRYPTION_KEY_BITS);
            return Base64.getEncoder().encodeToString(generator.generateKey().getEncoded());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("AES is unavailable", impossible);
        }
    }

    private static final class ConsoleAuthConfigSource extends AbstractConfigSource {

        private final Map<String, String> values;

        ConsoleAuthConfigSource(Map<String, String> values) {
            super("QlawkusConsoleAuthConfigSource", ORDINAL);
            this.values = Map.copyOf(values);
        }

        @Override
        public Set<String> getPropertyNames() {
            return values.keySet();
        }

        @Override
        public String getValue(String propertyName) {
            return values.get(propertyName);
        }
    }
}
