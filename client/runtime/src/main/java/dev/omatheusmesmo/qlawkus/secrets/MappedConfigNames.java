package dev.omatheusmesmo.qlawkus.secrets;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tells whether a configuration name would fail the boot because it sits under a {@code @ConfigMapping}
 * root and matches none of that root's properties. SmallRye Config rejects exactly that case
 * ({@code SRCFG00050 ... does not map to any root}), so a keystore entry such as a misspelt
 * {@code qlawkus.shell.git-emial} stops the process before it binds its port.
 *
 * <p>
 * The answer comes from the {@code quarkus-config-doc} model every extension bundles in its runtime
 * jar, the same resource the config editor reads, so it reflects the extensions actually on the
 * classpath and needs no list kept by hand. A name outside every mapped root is never rejected: SmallRye
 * does not validate it either. Only the {@code qlawkus} roots count: the framework's own roots
 * ({@code quarkus.*}) only warn about a name they do not know, and their models do not list every key.
 * A credential the agent keeps in the keystore for its own use, such as an
 * MCP connection's OAuth tokens, also sits under a mapped root without being a property; callers consult
 * {@link SecretPropertyCatalog} for those. A map entry such as {@code qlawkus.shell.secret-env."GH_TOKEN"} is
 * modelled with a quoted placeholder for its key, which matches any key, quoted or not.
 */
public final class MappedConfigNames {

    private static final String MODEL_LOCATION = "META-INF/quarkus-config-doc/quarkus-config-model.json";
    private static final String OWN_NAMESPACE = "qlawkus";
    private static final String KEY = "(?:\"[^\"]*\"|[^.\"]+)";
    private static final Pattern SEGMENT = Pattern.compile("\"[^\"]*\"|[^.\"]+");
    private static final Pattern INDEX = Pattern.compile("\\[\\d+]");

    private static volatile MappedConfigNames classpath;

    private final Set<String> roots;
    private final List<Pattern> properties;

    private MappedConfigNames(Set<String> roots, List<Pattern> properties) {
        this.roots = roots;
        this.properties = properties;
    }

    /**
     * The names mapped by every extension on the context classloader, read once and kept.
     */
    public static MappedConfigNames classpath() {
        MappedConfigNames loaded = classpath;
        if (loaded == null) {
            loaded = load(Thread.currentThread().getContextClassLoader());
            classpath = loaded;
        }
        return loaded;
    }

    static MappedConfigNames load(ClassLoader loader) {
        ObjectMapper json = JsonMapper.builder().build();
        Set<String> roots = new TreeSet<>();
        List<Pattern> properties = new ArrayList<>();
        try {
            Enumeration<URL> resources = loader.getResources(MODEL_LOCATION);
            while (resources.hasMoreElements()) {
                try (InputStream stream = resources.nextElement().openStream()) {
                    JsonNode model = json.readTree(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
                    for (JsonNode root : model.path("configRoots")) {
                        String prefix = root.path("prefix").asText("");
                        if (prefix.equals(OWN_NAMESPACE) || prefix.startsWith(OWN_NAMESPACE + ".")) {
                            roots.add(prefix);
                        }
                        collect(root, properties);
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the config model of the extensions", e);
        }
        return new MappedConfigNames(roots, properties);
    }

    /**
     * Whether {@code name} lies under a mapped root yet matches none of the properties mapped there.
     */
    public boolean rejects(String name) {
        if (name == null || !underARoot(name)) {
            return false;
        }
        String plain = INDEX.matcher(name).replaceAll("");
        for (Pattern property : properties) {
            if (property.matcher(plain).matches()) {
                return false;
            }
        }
        return true;
    }

    private boolean underARoot(String name) {
        for (String root : roots) {
            if (name.equals(root) || name.startsWith(root + ".")) {
                return true;
            }
        }
        return false;
    }

    private static void collect(JsonNode node, List<Pattern> into) {
        if (node.isObject()) {
            JsonNode property = node.path("path").path("property");
            if (property.isTextual()) {
                into.add(pattern(property.asText()));
            }
            for (Map.Entry<String, JsonNode> field : node.properties()) {
                collect(field.getValue(), into);
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                collect(child, into);
            }
        }
    }

    private static Pattern pattern(String property) {
        StringBuilder regex = new StringBuilder();
        Matcher segments = SEGMENT.matcher(property);
        while (segments.find()) {
            if (!regex.isEmpty()) {
                regex.append("\\.");
            }
            String segment = segments.group();
            regex.append(segment.startsWith("\"") ? KEY : Pattern.quote(segment));
        }
        return Pattern.compile(regex.toString());
    }
}
