package dev.omatheusmesmo.qlawkus.specialists;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * A specialist written as Markdown: YAML frontmatter with {@code name}, {@code description} and optionally
 * {@code model} and {@code tools}, then the instructions. Every problem is an {@link IllegalArgumentException}
 * whose message says what is wrong and never quotes the file.
 */
public record SpecialistFile(String name, String description, String model, List<String> tools,
        String instructions) {

    private static final ObjectMapper YAML = YAMLMapper.builder().build();
    private static final String FENCE = "---\n";
    private static final Set<String> KEYS = Set.of("name", "description", "model", "tools");

    public static SpecialistFile parse(String source) {
        String text = source.replace("\r\n", "\n");
        int end = text.indexOf("\n" + FENCE);
        if (!text.startsWith(FENCE) || end < 0) {
            throw new IllegalArgumentException("it must start with frontmatter between two lines of ---");
        }
        JsonNode frontmatter = frontmatter(text.substring(FENCE.length(), end + 1));
        for (String key : frontmatter.propertyNames()) {
            if (!KEYS.contains(key)) {
                throw new IllegalArgumentException("the frontmatter may only hold name, description, model and tools");
            }
        }
        String name = text(frontmatter, "name");
        if (!SpecialistDefinition.validId(name)) {
            throw new IllegalArgumentException(
                    "name must be 1 to 32 lower case letters, digits or hyphens and start with a letter");
        }
        String description = text(frontmatter, "description");
        if (description == null || description.length() > SpecialistDefinition.MAX_DESCRIPTION) {
            throw new IllegalArgumentException(
                    "description must hold 1 to " + SpecialistDefinition.MAX_DESCRIPTION + " characters");
        }
        String instructions = text.substring(end + 1 + FENCE.length()).strip();
        if (instructions.isEmpty() || instructions.length() > SpecialistDefinition.MAX_INSTRUCTIONS) {
            throw new IllegalArgumentException(
                    "the instructions must hold 1 to " + SpecialistDefinition.MAX_INSTRUCTIONS + " characters");
        }
        return new SpecialistFile(name, description, text(frontmatter, "model"), tools(frontmatter), instructions);
    }

    private static JsonNode frontmatter(String yaml) {
        JsonNode parsed;
        try {
            parsed = YAML.readTree(yaml);
        } catch (JacksonException malformed) {
            throw new IllegalArgumentException("the frontmatter is not valid YAML");
        }
        if (parsed == null || !parsed.isObject()) {
            throw new IllegalArgumentException("the frontmatter must be a list of keys and values");
        }
        return parsed;
    }

    private static String text(JsonNode frontmatter, String key) {
        JsonNode value = frontmatter.get(key);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw new IllegalArgumentException(key + " must be text");
        }
        return value.stringValue().isBlank() ? null : value.stringValue().strip();
    }

    private static List<String> tools(JsonNode frontmatter) {
        JsonNode value = frontmatter.get("tools");
        if (value == null || value.isNull()) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        if (value.isArray()) {
            for (JsonNode tool : value) {
                if (tool.isString()) {
                    names.add(tool.stringValue().strip());
                }
            }
        }
        if (!value.isArray() || names.size() != value.size()) {
            throw new IllegalArgumentException("tools must be a list of names");
        }
        return List.copyOf(names);
    }
}
