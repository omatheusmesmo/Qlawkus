package dev.omatheusmesmo.qlawkus.console.management;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.StreamSupport;

import org.jboss.logging.Logger;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

final class ScheduleTemplateCatalog {
    private static final Logger LOG = Logger.getLogger(ScheduleTemplateCatalog.class);
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();
    static final String RESOURCE = "META-INF/qlawkus/schedule-templates.json";
    private static final Map<String, String> CAPABILITIES = Map.of(
            "qlawkus.google.calendar", "Google Calendar", "qlawkus.google.gmail", "Gmail");

    record Entry(String id, String title, String description, String prompt, String time,
            List<String> days, List<String> requires) {
    }

    static List<Entry> load(Optional<Path> customFile) {
        var entries = new LinkedHashMap<String, Entry>();
        var loader = ScheduleTemplateCatalog.class.getClassLoader();
        try (var streams = loader.resources(RESOURCE)) {
            streams.forEach(url -> {
                try (var input = url.openStream()) {
                    read(input, entries);
                } catch (IOException | JacksonException e) {
                    LOG.warn("Cannot read schedule templates from " + url, e);
                }
            });
        } catch (UncheckedIOException e) {
            LOG.warn("Cannot enumerate bundled schedule templates.", e);
        }
        customFile.ifPresent(path -> {
            try (var input = Files.newInputStream(path)) {
                read(input, entries);
            } catch (IOException | JacksonException e) {
                LOG.warn("Cannot read schedule templates from " + path, e);
            }
        });
        return List.copyOf(entries.values());
    }

    private static void read(InputStream input, Map<String, Entry> entries) {
        JsonNode root = MAPPER.readTree(input);
        if (root == null || !root.isArray()) {
            LOG.warn("Schedule templates must be a JSON array.");
            return;
        }
        int index = 0;
        for (JsonNode node : root) {
            index++;
            try {
                String id = text(node, "id");
                if (!id.matches("[a-z][a-z0-9-]*")) {
                    throw new IllegalArgumentException("invalid id");
                }
                String time = text(node, "time");
                List<String> days = strings(node, "days");
                TemplateSchedule.parse(time, days);
                List<String> requires = strings(node, "requires");
                if (!requires.stream().allMatch(CAPABILITIES::containsKey)) {
                    throw new IllegalArgumentException("unknown required capability");
                }
                var entry = new Entry(id, text(node, "title"), text(node, "description"),
                        text(node, "prompt"), time, days, requires);
                if (entries.putIfAbsent(id, entry) != null) {
                    LOG.warnf("Skipping duplicate schedule template id: %s", id);
                }
            } catch (IllegalArgumentException e) {
                LOG.warnf("Skipping invalid schedule template at entry %d: %s", index, e.getMessage());
            }
        }
    }

    static String capabilityLabel(String name) {
        return CAPABILITIES.get(name);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException(field + " must be nonempty text");
        }
        return value.asText();
    }

    private static List<String> strings(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isArray() || StreamSupport.stream(value.spliterator(), false)
                .anyMatch(item -> !item.isTextual() || item.asText().isBlank())) {
            throw new IllegalArgumentException(field + " must be an array of strings");
        }
        return StreamSupport.stream(value.spliterator(), false).map(JsonNode::asText).toList();
    }
}
