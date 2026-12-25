package dev.omatheusmesmo.qlawkus.tool.shell;

import java.time.Instant;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Maps a {@link JobRecord} field by field through Jackson's tree model, so a native image needs no reflective
 * serialization metadata for it.
 */
final class JobRecordJson {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private JobRecordJson() {
    }

    static String write(JobRecord record) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("id", record.id());
        node.put("owner", record.owner());
        node.put("label", record.label());
        node.put("command", record.command());
        node.put("startedAt", record.startedAt().toString());
        putNullable(node, "endedAt", record.endedAt() == null ? null : record.endedAt().toString());
        node.put("state", record.state());
        if (record.exitCode() == null) {
            node.putNull("exitCode");
        } else {
            node.put("exitCode", record.exitCode());
        }
        putNullable(node, "message", record.message());
        node.put("dropped", record.dropped());
        return MAPPER.writeValueAsString(node);
    }

    static JobRecord read(String text) {
        JsonNode node = MAPPER.readTree(text);
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("not a job record");
        }
        for (String required : new String[] { "id", "owner", "startedAt", "state" }) {
            if (!node.path(required).isTextual()) {
                throw new IllegalArgumentException("missing " + required);
            }
        }
        String ended = text(node.path("endedAt"));
        return new JobRecord(node.path("id").asText(), node.path("owner").asText(), text(node.path("label")),
                text(node.path("command")), Instant.parse(node.path("startedAt").asText()),
                ended == null ? null : Instant.parse(ended), node.path("state").asText(),
                node.path("exitCode").isInt() ? node.path("exitCode").asInt() : null, text(node.path("message")),
                node.path("dropped").asLong(0L));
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
