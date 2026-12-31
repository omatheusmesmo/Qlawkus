package dev.omatheusmesmo.qlawkus.skill;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reads and writes the usage sidecar through Jackson's tree model, field by field, so no type is
 * found by reflection: a native image needs no registration for it, and a type added to
 * {@link SkillUsage} fails the round-trip test instead of failing silently on a running instance.
 * The layout is the one the reflective mapper wrote, so existing files keep reading. A proposal is written as an
 * archived skill with a flag of its own: a release that knows no proposals then keeps it out of the prompt, where a
 * state it cannot read would make it drop the use of every skill.
 */
final class SkillUsageJson {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();
    private static final String PROPOSED = "proposed";

    private SkillUsageJson() {
    }

    static Map<String, SkillUsage> read(String json) {
        Map<String, SkillUsage> usage = new LinkedHashMap<>();
        JsonNode root = MAPPER.readTree(json);
        if (root == null || !root.isObject()) {
            return usage;
        }
        root.properties().forEach(entry -> usage.put(entry.getKey(), usage(entry.getValue())));
        return usage;
    }

    static String write(Map<String, SkillUsage> usage) {
        ObjectNode root = MAPPER.createObjectNode();
        usage.forEach((name, value) -> root.set(name, node(value)));
        return MAPPER.writeValueAsString(root);
    }

    private static ObjectNode node(SkillUsage value) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("lastUsedEpochMs", value.lastUsedEpochMs());
        node.put("useCount", value.useCount());
        boolean proposed = value.state() == SkillState.PROPOSED;
        node.put("state", (proposed ? SkillState.ARCHIVED : value.state()).name());
        node.put(PROPOSED, proposed);
        node.put("pinned", value.pinned());
        node.put("creator", value.creator().name());
        node.put("createdEpochMs", value.createdEpochMs());
        SkillOrigin origin = value.origin();
        if (origin == null) {
            node.putNull("origin");
        } else {
            ObjectNode originNode = node.putObject("origin");
            originNode.put("source", origin.source());
            originNode.put("candidate", origin.candidate());
            originNode.put("installedEpochMs", origin.installedEpochMs());
        }
        ObjectNode files = node.putObject("files");
        new TreeMap<>(value.files()).forEach(files::put);
        return node;
    }

    private static SkillUsage usage(JsonNode node) {
        return new SkillUsage(
                node.path("lastUsedEpochMs").asLong(0L),
                node.path("useCount").asLong(0L),
                state(node),
                node.path("pinned").asBoolean(false),
                origin(node.path("origin")),
                SkillCreator.valueOf(node.path("creator").asText(SkillCreator.UNKNOWN.name())),
                node.path("createdEpochMs").asLong(0L),
                files(node.path("files")));
    }

    private static Map<String, String> files(JsonNode node) {
        return node.properties().stream().collect(Collectors.toMap(Map.Entry::getKey, file -> file.getValue().asString("")));
    }

    private static SkillState state(JsonNode node) {
        SkillState state = SkillState.valueOf(node.path("state").asText(SkillState.ACTIVE.name()));
        return state == SkillState.ARCHIVED && node.path(PROPOSED).asBoolean(false) ? SkillState.PROPOSED : state;
    }

    private static SkillOrigin origin(JsonNode node) {
        if (!node.isObject()) {
            return null;
        }
        return new SkillOrigin(
                node.path("source").asText(null),
                node.path("candidate").asText(null),
                node.path("installedEpochMs").asLong(0L));
    }
}
