package dev.omatheusmesmo.qlawkus.config;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.eclipse.microprofile.config.spi.ConfigSource;

import dev.omatheusmesmo.qlawkus.secrets.KeystoreSecretConfigSourceFactory;
import io.smallrye.config.ConfigSourceContext;
import io.smallrye.config.ConfigValue;
import io.smallrye.config.PropertiesConfigSource;

/**
 * Switches a tool's own named database on once the operator gives it a URL, so an extension that owns a
 * datasource can ride in the published image without a database to migrate.
 *
 * <p>
 * The published image is built with no URL for these datasources, which leaves them, their Hibernate ORM
 * persistence unit and their Flyway at Quarkus' inactive default. A URL that arrives at boot (the
 * {@code QUARKUS_DATASOURCE_<NAME>_JDBC_URL} variable or the console keystore) is passed on as the datasource URL and turns the
 * three on explicitly.
 * Without one all three are switched off explicitly, because the persistence unit would otherwise fail the
 * boot looking for its datasource, except outside {@code prod} while dev services may still provide the database. The keystore
 * is not visible to a plain factory, see
 * {@link KeystoreSecretConfigSourceFactory#withStoredSecrets}.
 */
public final class NamedDatasourceConfigSource {

    private static final int ORDINAL = 90;

    private NamedDatasourceConfigSource() {
    }

    /**
     * The sources for one named datasource.
     *
     * @param plainContext the context the factory received
     * @param datasource the datasource and persistence unit name, such as {@code brag}
     */
    public static Iterable<ConfigSource> sources(ConfigSourceContext plainContext, String datasource) {
        ConfigSourceContext context = KeystoreSecretConfigSourceFactory.withStoredSecrets(plainContext);
        Optional<String> url = configuredUrl(context, datasource);
        boolean configured = url.isPresent();
        if (!configured && devServicesMayProvide(context, datasource)) {
            return List.of();
        }
        String active = String.valueOf(configured);
        String key = mapKey(datasource);
        Map<String, String> values = new HashMap<>();
        url.ifPresent(value -> values.put("quarkus.datasource." + key + ".jdbc.url", value));
        values.put("quarkus.datasource." + key + ".active", active);
        values.put("quarkus.hibernate-orm." + key + ".active", active);
        values.put("quarkus.flyway." + key + ".active", active);
        return List.of(new PropertiesConfigSource(values, "qlawkus-datasource-" + datasource, ORDINAL));
    }

    /**
     * The URL under either spelling of the datasource name.
     * A lookup by name matches exactly: the environment answers to the unquoted form, while the keystore and a
     * properties file hold the quoted one Quarkus documents for a name such as {@code google-auth}.
     */
    private static Optional<String> configuredUrl(ConfigSourceContext context, String datasource) {
        return Stream.of(datasource, "\"" + datasource + "\"")
                .map(name -> context.getValue("quarkus.datasource." + name + ".jdbc.url"))
                .filter(url -> url != null && url.getValue() != null && !url.getValue().isBlank())
                .map(url -> url.getValue().trim())
                .findFirst();
    }

    /**
     * A plain name is written unquoted, the form the environment ({@code QUARKUS_DATASOURCE_BRAG_JDBC_URL}) and the
     * keystore give the URL in. A quoted key beside that unquoted one makes SmallRye warn SRCFG01009 at every boot.
     * Any other name keeps the quoted form Quarkus requires for it.
     */
    private static String mapKey(String datasource) {
        return datasource.matches("[a-z0-9]+") ? datasource : "\"" + datasource + "\"";
    }

    /**
     * Dev services start a database and hand its URL over only after this factory has run, so outside
     * {@code prod} the missing URL is not final unless the operator turned them off for this datasource.
     */
    private static boolean devServicesMayProvide(ConfigSourceContext context, String datasource) {
        if (context.getProfiles().contains("prod")) {
            return false;
        }
        for (String key : List.of("quarkus.datasource.\"" + datasource + "\".devservices.enabled",
                "quarkus.datasource." + datasource + ".devservices.enabled")) {
            ConfigValue enabled = context.getValue(key);
            if (enabled != null && "false".equalsIgnoreCase(enabled.getValue())) {
                return false;
            }
        }
        return true;
    }
}
