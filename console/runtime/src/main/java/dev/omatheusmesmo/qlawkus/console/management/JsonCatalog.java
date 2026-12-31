package dev.omatheusmesmo.qlawkus.console.management;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.StreamSupport;

import org.jboss.logging.Logger;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Entries read from JSON arrays: the ones extensions bundle and the ones a distribution brings in a file. An entry that
 * is not valid is left out with a warning, so one mistake does not cost the others, and the first of two equal ids wins.
 */
final class JsonCatalog<T> {

    private static final Logger LOG = Logger.getLogger(JsonCatalog.class);
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();
    private static final String ID = "[a-z][a-z0-9-]*";

    private final String name;
    private final Function<JsonNode, T> parser;
    private final Map<String, T> entries = new LinkedHashMap<>();

    JsonCatalog(String name, Function<JsonNode, T> parser) {
        this.name = name;
        this.parser = parser;
    }

    JsonCatalog<T> addBundled(String resource) {
        try (var urls = JsonCatalog.class.getClassLoader().resources(resource)) {
            urls.forEach(url -> {
                try (var input = url.openStream()) {
                    read(input);
                } catch (IOException | JacksonException e) {
                    LOG.warnf(e, "Cannot read %ss from %s", name, url);
                }
            });
        } catch (UncheckedIOException e) {
            LOG.warnf(e, "Cannot enumerate the bundled %ss", name);
        }
        return this;
    }

    JsonCatalog<T> addFile(Path file) {
        try (var input = Files.newInputStream(file)) {
            read(input);
        } catch (IOException | JacksonException e) {
            LOG.warnf(e, "Cannot read %ss from %s", name, file);
        }
        return this;
    }

    List<T> entries() {
        return List.copyOf(entries.values());
    }

    private void read(InputStream input) {
        JsonNode root = MAPPER.readTree(input);
        if (root == null || !root.isArray()) {
            LOG.warnf("The %ss must be a JSON array", name);
            return;
        }
        int index = 0;
        for (JsonNode node : root) {
            index++;
            try {
                String id = text(node, "id");
                if (!id.matches(ID)) {
                    throw new IllegalArgumentException("invalid id");
                }
                if (entries.putIfAbsent(id, parser.apply(node)) != null) {
                    LOG.warnf("Skipping duplicate %s id: %s", name, id);
                }
            } catch (IllegalArgumentException e) {
                LOG.warnf("Skipping invalid %s at entry %d: %s", name, index, e.getMessage());
            }
        }
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!isText(value)) {
            throw new IllegalArgumentException(field + " must be nonempty text");
        }
        return value.stringValue();
    }

    static List<String> strings(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isArray() || !StreamSupport.stream(value.spliterator(), false).allMatch(JsonCatalog::isText)) {
            throw new IllegalArgumentException(field + " must be an array of strings");
        }
        return StreamSupport.stream(value.spliterator(), false).map(JsonNode::stringValue).toList();
    }

    private static boolean isText(JsonNode value) {
        return value.isString() && !value.stringValue().isBlank();
    }
}
