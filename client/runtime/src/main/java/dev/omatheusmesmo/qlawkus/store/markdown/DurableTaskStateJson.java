package dev.omatheusmesmo.qlawkus.store.markdown;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import dev.omatheusmesmo.qlawkus.agent.ledger.DurableTaskState;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskCheckpoint;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedger;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Maps a durable task state through Jackson's tree model, so no type is found by reflection and a native image needs
 * no registration for it. A missing list or optional part reads as empty or absent, unknown fields are ignored, and a
 * record without its {@code updatedAt} is refused, since the store could not order it against another copy.
 */
public final class DurableTaskStateJson {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private DurableTaskStateJson() {
    }

    public static String write(DurableTaskState state) {
        ObjectNode node = MAPPER.createObjectNode();
        ArrayNode created = node.putArray("created");
        state.created().forEach(created::add);
        if (state.lastVerification() != null) {
            ObjectNode verification = node.putObject("lastVerification");
            verification.put("kind", state.lastVerification().kind());
            verification.put("passed", state.lastVerification().passed());
            verification.put("failingLine", state.lastVerification().failingLine());
            verification.put("step", state.lastVerification().step());
        }
        if (state.checkpoint() != null) {
            TaskCheckpoint checkpoint = state.checkpoint();
            ObjectNode entry = node.putObject("checkpoint");
            entry.put("round", checkpoint.round());
            entry.put("objective", checkpoint.objective());
            entry.put("done", checkpoint.done());
            entry.put("blockedBy", checkpoint.blockedBy());
            entry.put("next", checkpoint.next());
            entry.put("files", checkpoint.files());
        }
        node.put("updatedAt", state.updatedAt().toString());
        return MAPPER.writeValueAsString(node);
    }

    public static DurableTaskState read(String json) {
        JsonNode node = MAPPER.readTree(json);
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("not a durable task state record");
        }
        JsonNode updatedAt = node.path("updatedAt");
        if (!updatedAt.isTextual()) {
            throw new IllegalArgumentException("a durable task state record needs its update time");
        }
        return new DurableTaskState(created(node.path("created")), verification(node.path("lastVerification")),
                checkpoint(node.path("checkpoint")), Instant.parse(updatedAt.asString()));
    }

    private static List<String> created(JsonNode node) {
        List<String> created = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(entry -> {
                if (entry.isTextual()) {
                    created.add(entry.asString());
                }
            });
        }
        return created;
    }

    private static TaskLedger.Verification verification(JsonNode node) {
        if (!node.isObject()) {
            return null;
        }
        return new TaskLedger.Verification(node.path("kind").asString(), node.path("passed").asBoolean(),
                node.path("failingLine").asString(), node.path("step").asInt());
    }

    private static TaskCheckpoint checkpoint(JsonNode node) {
        if (!node.isObject()) {
            return null;
        }
        return new TaskCheckpoint(node.path("round").asInt(), node.path("objective").asString(),
                node.path("done").asString(), node.path("blockedBy").asString(), node.path("next").asString(),
                node.path("files").asString());
    }
}
