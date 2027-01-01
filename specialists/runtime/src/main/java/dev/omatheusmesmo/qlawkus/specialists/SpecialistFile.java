package dev.omatheusmesmo.qlawkus.specialists;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;
import tools.jackson.dataformat.yaml.YAMLWriteFeature;

/**
 * A specialist written as Markdown: YAML frontmatter with {@code name}, {@code description} and optionally
 * {@code model} and {@code tools}, then the instructions. Every problem is an {@link IllegalArgumentException}
 * whose message says what is wrong and never quotes the file.
 *
 * @param area the kind of work of a shipped role, which is also among the other keys because only those have one
 * @param tools the names in a YAML list, or in one text with commas between them, as other agents write them
 * @param enabledByDefault whether a shipped role starts enabled ({@code default: on} or omitted)
 * @param otherKeys what else the frontmatter holds
 */
public record SpecialistFile(String name, String description, String area, String model, List<String> tools,
        String instructions, boolean enabledByDefault, List<String> otherKeys) {

    static final ObjectMapper YAML = YAMLMapper.builder().disable(YAMLWriteFeature.WRITE_DOC_START_MARKER)
            .disable(YAMLWriteFeature.SPLIT_LINES).build();
    private static final String FENCE = "---\n";
    private static final int MAX_AREA = 40;
    private static final String AREA_KEY = "area";
    private static final String DEFAULT_KEY = "default";
    private static final Set<String> KEYS = Set.of("name", "description", "model", "tools");

    /** Reads a file that an extension ships, which has a description and nothing that is not known. */
    public static SpecialistFile parse(String source) {
        SpecialistFile file = read(source, true);
        if (!Set.of(AREA_KEY, DEFAULT_KEY).containsAll(file.otherKeys())) {
            throw new IllegalArgumentException(
                    "the frontmatter may only hold name, description, area, default, model and tools");
        }
        if (file.area() != null && file.area().length() > MAX_AREA) {
            throw new IllegalArgumentException("area must hold 1 to " + MAX_AREA + " characters");
        }
        if (file.description() == null) {
            throw badDescription();
        }
        return file;
    }

    /** Reads a file that can come from another agent, so it may have no description and may hold other keys. */
    public static SpecialistFile read(String source) {
        return read(source, false);
    }

    private static SpecialistFile read(String source, boolean strictDefault) {
        String text = source.replace("\r\n", "\n");
        int end = text.indexOf("\n" + FENCE);
        if (!text.startsWith(FENCE) || end < 0) {
            throw new IllegalArgumentException("it must start with frontmatter between two lines of ---");
        }
        JsonNode frontmatter = frontmatter(text.substring(FENCE.length(), end + 1));
        String name = text(frontmatter, "name");
        if (!SpecialistDefinition.validId(name)) {
            throw new IllegalArgumentException(
                    "name must be 1 to 32 lower case letters, digits or hyphens and start with a letter");
        }
        String description = text(frontmatter, "description");
        if (description != null && description.length() > SpecialistDefinition.MAX_DESCRIPTION) {
            throw badDescription();
        }
        String instructions = text.substring(end + 1 + FENCE.length()).strip();
        if (instructions.isEmpty() || instructions.length() > SpecialistDefinition.MAX_INSTRUCTIONS) {
            throw new IllegalArgumentException(
                    "the instructions must hold 1 to " + SpecialistDefinition.MAX_INSTRUCTIONS + " characters");
        }
        return new SpecialistFile(name, description, areaOf(frontmatter), text(frontmatter, "model"), tools(frontmatter),
                instructions, defaultOf(frontmatter, strictDefault),
                frontmatter.propertyNames().stream().filter(key -> !KEYS.contains(key)).toList());
    }

    /** Writes a specialist as the file that {@link #read} reads back. */
    static String write(SpecialistDefinition specialist) {
        ObjectNode frontmatter = YAML.createObjectNode().put("name", specialist.id());
        if (specialist.description() != null) {
            frontmatter.put("description", specialist.description());
        }
        frontmatter.put("model", specialist.model().word());
        return FENCE + YAML.writeValueAsString(frontmatter) + FENCE + specialist.instructions() + "\n";
    }

    private static IllegalArgumentException badDescription() {
        return new IllegalArgumentException(
                "description must hold 1 to " + SpecialistDefinition.MAX_DESCRIPTION + " characters");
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

    /** Only a shipped role has an area, so one of another shape in a file from elsewhere is no reason to refuse it. */
    private static String areaOf(JsonNode frontmatter) {
        return frontmatter.path(AREA_KEY).isString() ? text(frontmatter, AREA_KEY) : null;
    }

    private static boolean defaultOf(JsonNode frontmatter, boolean strict) {
        JsonNode value = frontmatter.get(DEFAULT_KEY);
        if (value == null || value.isNull()) {
            return true;
        }
        if (value.isString()) {
            String word = value.stringValue().strip();
            if ("on".equals(word)) {
                return true;
            }
            if ("off".equals(word)) {
                return false;
            }
        }
        if (strict) {
            throw new IllegalArgumentException("default must be on or off");
        }
        return true;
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
        if (value.isString()) {
            return Arrays.stream(value.stringValue().split(",")).map(String::strip).filter(name -> !name.isEmpty()).toList();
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
