package dev.omatheusmesmo.qlawkus.activity;

import java.time.Instant;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Maps an {@link ActivityEntry} field by field through Jackson's tree model so native images need
 * no reflective serialization metadata for activity records.
 */
final class ActivityEntryJson {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private ActivityEntryJson() {
    }

    static String write(ActivityEntry entry) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("when", entry.when().toString());
        node.put("kind", entry.kind().name());
        node.put("name", entry.name());
        node.put("outcome", entry.outcome());
        node.put("durationMs", entry.durationMs());
        putNullable(node, "destination", entry.destination());
        putNullable(node, "conversationId", entry.conversationId());
        return MAPPER.writeValueAsString(node);
    }

    static ActivityEntry read(String line) {
        JsonNode node = MAPPER.readTree(line);
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("not an activity entry");
        }
        JsonNode whenNode = node.path("when");
        JsonNode kindNode = node.path("kind");
        if (!whenNode.isTextual() || !kindNode.isTextual()) {
            throw new IllegalArgumentException("missing required activity fields");
        }
        Instant when = Instant.parse(whenNode.asText());
        ActivityKind kind = ActivityKind.valueOf(kindNode.asText());
        String name = text(node.path("name"));
        String outcome = text(node.path("outcome"));
        long durationMs = node.path("durationMs").asLong(0L);
        String destination = text(node.path("destination"));
        String conversationId = text(node.path("conversationId"));
        return new ActivityEntry(when, kind, name, outcome, durationMs, destination, conversationId);
    }

    private static void putNullable(ObjectNode node, String field, String value) {
        if (value == null) {
            node.putNull(field);
        } else {
            node.put(field, value);
        }
    }

    private static String text(JsonNode node) {
        return node.isTextual() ? node.asText() : null;
    }
}
