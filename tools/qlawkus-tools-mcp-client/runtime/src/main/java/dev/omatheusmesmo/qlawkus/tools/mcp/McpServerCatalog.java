package dev.omatheusmesmo.qlawkus.tools.mcp;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import org.jboss.logging.Logger;

import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Catalog metadata only. Reading a catalog never launches a process or connects to a server. */
public final class McpServerCatalog {
    private static final int MAX_BYTES = 256 * 1024;
    private static final Logger LOG = Logger.getLogger(McpServerCatalog.class);
    public static final String BUILTIN = "META-INF/qlawkus-mcp-catalog.json";
    public static final String EXTRA = "META-INF/qlawkus-mcp-catalog-extra.json";

    public record Credential(String name, boolean secret, String instructions) {
        public Credential {
            text(name);
            text(instructions);
        }
    }

    public record Entry(String id, String name, String description, McpTransport transport, String url,
            List<String> command, List<Credential> credentials, List<AccessClass> access,
            String source, LocalDate checked) {
        public Entry {
            text(id);
            text(name);
            text(description);
            text(source);
            var origin = URI.create(source);
            if (!"https".equals(origin.getScheme()) || origin.getHost() == null || origin.getUserInfo() != null
                    || checked == null || transport == null) {
                throw new IllegalArgumentException();
            }
            command = command == null ? List.of() : List.copyOf(command);
            credentials = List.copyOf(credentials);
            access = List.copyOf(access);
            boolean http = transport == McpTransport.HTTP;
            if (http) {
                text(url);
                if (!url.startsWith("https://")) {
                    throw new IllegalArgumentException();
                }
            } else {
                command.forEach(McpServerCatalog::text);
            }
            McpConnectionValidator.validate(template(id, transport, url, command, credentials));
        }

        public McpConnection connection() {
            return template(id, transport, url, command, credentials);
        }

        private static McpConnection template(String id, McpTransport transport, String url, List<String> command,
                List<Credential> credentials) {
            boolean http = transport == McpTransport.HTTP;
            Map<String, String> refs = new LinkedHashMap<>();
            String kind = http ? "headers" : "environment";
            for (Credential field : credentials) {
                String target = http ? field.name().toLowerCase(Locale.ROOT) : field.name();
                String alias = "qlawkus.mcp.servers." + id + "." + kind + "." + target;
                if (!field.secret() || refs.putIfAbsent(field.name(), alias) != null) {
                    throw new IllegalArgumentException();
                }
            }
            return new McpConnection(id, transport, true, url, command,
                    http ? refs : Map.of(), http ? Map.of() : refs, null);
        }
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final ObjectMapper mapper;
    private final Consumer<String> warn;

    McpServerCatalog(ObjectMapper mapper, Consumer<String> warn) {
        this.mapper = mapper;
        this.warn = warn;
    }

    static List<Entry> load(ObjectMapper mapper) {
        var catalog = new McpServerCatalog(mapper, LOG::warn);
        catalog.readResources(BUILTIN);
        catalog.readResources(EXTRA);
        return catalog.entries();
    }

    void readResources(String path) {
        try {
            var urls = Thread.currentThread().getContextClassLoader().getResources(path);
            int index = 0;
            while (urls.hasMoreElements()) {
                var resource = urls.nextElement();
                String source = path + " (resource " + ++index + ")";
                try (var stream = resource.openStream()) {
                    byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
                    if (bytes.length > MAX_BYTES) {
                        warn.accept("Skipping oversized MCP catalog " + source);
                    } else {
                        add(source, new String(bytes, StandardCharsets.UTF_8));
                    }
                } catch (IOException failure) {
                    warn.accept("Cannot read MCP catalog " + source);
                }
            }
        } catch (IOException failure) {
            warn.accept("Cannot locate MCP catalog " + path);
        }
    }

    // Reject scalar coercion (including enum ordinals) before binding the records.
    private static void checkTypes(JsonNode item) {
        for (String field : List.of("id", "name", "description", "source", "transport", "checked")) {
            if (!item.path(field).isString()) {
                throw new IllegalArgumentException();
            }
        }
        if (item.hasNonNull("url") && !item.path("url").isString()) {
            throw new IllegalArgumentException();
        }
        for (String field : List.of("access", "command")) {
            if (field.equals("command") && !item.has(field)) {
                continue;
            }
            if (!item.path(field).isArray() || item.path(field).values().stream().anyMatch(value -> !value.isString())) {
                throw new IllegalArgumentException();
            }
        }
        if (!item.path("credentials").isArray()) {
            throw new IllegalArgumentException();
        }
        for (var credential : item.path("credentials")) {
            if (!credential.path("name").isString() || !credential.path("instructions").isString()
                    || !credential.path("secret").isBoolean()) {
                throw new IllegalArgumentException();
            }
        }
    }

    void add(String source, String document) {
        JsonNode root;
        try {
            root = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(document);
        } catch (RuntimeException invalid) {
            warn.accept("Skipping malformed MCP catalog " + source);
            return;
        }
        if (root == null || !root.isArray()) {
            warn.accept("Expected an array of MCP catalog entries in " + source);
            return;
        }
        var reader = mapper.readerFor(Entry.class).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        int index = 0;
        for (var item : root) {
            index++;
            try {
                checkTypes(item);
                Entry entry = reader.readValue(item);
                if (entries.putIfAbsent(entry.id(), entry) != null) {
                    warn.accept("Skipping duplicate MCP catalog entry " + index + " in " + source);
                }
            } catch (RuntimeException invalid) {
                warn.accept("Skipping invalid MCP catalog entry " + index + " in " + source + " ("
                        + invalid.getClass().getSimpleName() + ")");
            }
        }
    }

    List<Entry> entries() {
        return List.copyOf(entries.values());
    }

    private static void text(String value) {
        if (value == null || value.isBlank()
                || value.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT
                        || Character.getType(c) == Character.LINE_SEPARATOR
                        || Character.getType(c) == Character.PARAGRAPH_SEPARATOR)) {
            throw new IllegalArgumentException();
        }
    }
}
