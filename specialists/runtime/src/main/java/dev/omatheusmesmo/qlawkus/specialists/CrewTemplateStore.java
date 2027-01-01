package dev.omatheusmesmo.qlawkus.specialists;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Persists crew templates in {@code crew-templates.json} next to {@code specialists.json} using the Jackson
 * tree model exclusively, so no DTO reflection is needed in native images.
 */
@ApplicationScoped
public class CrewTemplateStore {

    private static final int MAX_ENTRIES = 64;
    private static final int MAX_FILE_BYTES = 2 * 1024 * 1024;
    static final String FILE_NAME = "crew-templates.json";

    private final Path file;
    private final ObjectMapper json;

    @Inject
    CrewTemplateStore(AgentConfig agent, ObjectMapper json) {
        this(Path.of(agent.state().root(), FILE_NAME), json);
    }

    CrewTemplateStore(Path file, ObjectMapper json) {
        this.file = file;
        this.json = json;
    }

    /** Whether a template was ever saved, told from the file alone, which a turn asks without reading it. */
    boolean hasTemplates() {
        return Files.exists(file, LinkOption.NOFOLLOW_LINKS);
    }

    synchronized List<CrewTemplate> list() {
        return List.copyOf(load().values());
    }

    synchronized Optional<CrewTemplate> find(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(load().get(id));
    }

    synchronized Map<String, CrewTemplate> loadMap() {
        return load();
    }

    synchronized void saveAll(Collection<CrewTemplate> templates) {
        Map<String, CrewTemplate> sorted = new TreeMap<>();
        for (CrewTemplate template : templates) {
            sorted.put(template.id(), template);
        }
        persist(sorted);
    }

    private Map<String, CrewTemplate> load() {
        Map<String, CrewTemplate> templates = new TreeMap<>();
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            return templates;
        }
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_FILE_BYTES) {
                throw new IOException("Invalid crew templates file");
            }
            byte[] bytes;
            try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                bytes = input.readNBytes(MAX_FILE_BYTES + 1);
            }
            if (bytes.length > MAX_FILE_BYTES) {
                throw new IOException("Crew templates file exceeds byte budget");
            }
            if (bytes.length == 0 || new String(bytes, StandardCharsets.UTF_8).isBlank()) {
                return templates;
            }
            JsonNode root = json.readTree(bytes);
            if (root == null || root.isMissingNode() || root.isNull()) {
                return templates;
            }
            JsonNode entries;
            if (root.isArray()) {
                entries = root;
            } else if (root.isObject()) {
                if (root.isEmpty()) {
                    return templates;
                }
                JsonNode nested = root.get("templates");
                if (nested == null || !nested.isArray()) {
                    throw new IOException("Invalid crew templates object");
                }
                entries = nested;
            } else {
                throw new IOException("Invalid crew templates root");
            }
            if (entries.size() > MAX_ENTRIES) {
                throw new IOException("Crew templates file exceeds size budget");
            }
            for (JsonNode entry : entries) {
                CrewTemplate parsed = fromJson(entry);
                if (templates.putIfAbsent(parsed.id(), parsed) != null) {
                    throw new IOException("Duplicate crew template id");
                }
            }
            return templates;
        } catch (IOException | RuntimeException failure) {
            Log.warnf("Crew template store read failed (%s)", failure.getClass().getSimpleName());
            throw new SpecialistProblem(503, "The crew template store is unavailable.");
        }
    }

    private void persist(Map<String, CrewTemplate> templates) {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            ArrayNode root = json.createArrayNode();
            for (CrewTemplate template : templates.values()) {
                root.add(toJson(template));
            }
            Path temporary = Files.createTempFile(parent, "crew-templates-", ".tmp");
            try {
                Files.write(temporary, json.writeValueAsBytes(root));
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException | RuntimeException failure) {
            Log.warnf("Crew template store write failed (%s)", failure.getClass().getSimpleName());
            throw new SpecialistProblem(503, "The crew template store is unavailable.");
        }
    }

    private ObjectNode toJson(CrewTemplate template) {
        ObjectNode node = json.createObjectNode();
        node.put("id", template.id());
        node.put("title", template.title());
        ArrayNode placeholders = node.putArray("placeholders");
        template.placeholders().forEach(placeholders::add);
        node.put("confirmed", template.confirmed());
        node.put("unattended", template.unattended());
        putInstant(node, "createdAt", template.createdAt());
        putInstant(node, "updatedAt", template.updatedAt());
        putInstant(node, "confirmedAt", template.confirmedAt());
        ArrayNode tasks = node.putArray("tasks");
        for (CrewTemplateTask task : template.tasks()) {
            ObjectNode entry = tasks.addObject();
            entry.put("name", task.name());
            entry.put("brief", task.brief());
            entry.put("access", task.access().name());
            ArrayNode tools = entry.putArray("tools");
            task.tools().forEach(tools::add);
            entry.put("model", task.model().name());
            ArrayNode after = entry.putArray("after");
            task.after().forEach(after::add);
            entry.put("requiresSuccess", task.requiresSuccess());
            entry.put("worktree", task.worktree());
            if (task.specialist() != null) {
                entry.put("specialist", task.specialist());
            }
        }
        return node;
    }

    private static CrewTemplate fromJson(JsonNode node) throws IOException {
        if (node == null || !node.isObject()) {
            throw new IOException("Template entry must be an object");
        }
        String id = text(node, "id");
        String title = text(node, "title");
        if (!SpecialistDefinition.validId(id) || title == null || title.isBlank()) {
            throw new IOException("Invalid crew template metadata");
        }
        JsonNode tasksNode = node.path("tasks");
        if (!tasksNode.isArray() || tasksNode.isEmpty()) {
            throw new IOException("Crew template has no tasks");
        }
        List<CrewTemplateTask> tasks = new ArrayList<>();
        for (JsonNode taskNode : tasksNode) {
            if (!taskNode.isObject()) {
                throw new IOException("Crew template task must be an object");
            }
            String name = text(taskNode, "name");
            String brief = text(taskNode, "brief");
            if (name == null || name.isBlank() || brief == null || brief.isBlank()) {
                throw new IOException("Invalid crew template task");
            }
            CrewAccess access = CrewAccess.parse(text(taskNode, "access"));
            List<String> tools = stringList(taskNode.path("tools"));
            SpecialistsConfig.Tier model = parseTier(text(taskNode, "model"));
            List<String> after = stringList(taskNode.path("after"));
            boolean requiresSuccess = taskNode.path("requiresSuccess").asBoolean(false);
            tasks.add(new CrewTemplateTask(name, brief, access, tools, model, after, requiresSuccess,
                    text(taskNode, "worktree"), text(taskNode, "specialist")));
        }
        List<String> placeholders = stringList(node.path("placeholders"));
        boolean confirmed = node.path("confirmed").asBoolean(false);
        boolean unattended = node.path("unattended").asBoolean(false);
        Instant createdAt = instant(node, "createdAt");
        Instant updatedAt = instant(node, "updatedAt");
        Instant confirmedAt = instant(node, "confirmedAt");
        return new CrewTemplate(id, title, tasks, placeholders, confirmed, unattended, createdAt, updatedAt, confirmedAt);
    }

    private static SpecialistsConfig.Tier parseTier(String value) {
        if (value == null || value.isBlank()) {
            return SpecialistsConfig.Tier.DEFAULT;
        }
        try {
            return SpecialistsConfig.Tier.valueOf(value);
        } catch (IllegalArgumentException unknown) {
            return SpecialistsConfig.Tier.DEFAULT;
        }
    }

    private static List<String> stringList(JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node.isArray()) {
            for (JsonNode item : node) {
                if (item.isString()) {
                    values.add(item.asString());
                }
            }
        }
        return values;
    }

    private static void putInstant(ObjectNode node, String field, Instant value) {
        node.put(field, value == null ? null : value.toString());
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }

    private static Instant instant(JsonNode node, String field) {
        String value = text(node, field);
        return value == null ? null : Instant.parse(value);
    }
}
