package dev.omatheusmesmo.qlawkus.store.markdown;

import java.time.Instant;
import java.util.List;

import dev.omatheusmesmo.qlawkus.feedback.Rating;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Maps a mark on a reply through Jackson's tree model, so no type is found by reflection and a native image needs no
 * registration for it. Unknown fields are ignored and a missing list reads as empty.
 */
public final class ReplyFeedbackJson {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private ReplyFeedbackJson() {
    }

    public static String write(ReplyFeedback feedback) {
        return MAPPER.writeValueAsString(document(feedback));
    }

    public static ObjectNode document(ReplyFeedback feedback) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("turnId", feedback.turnId());
        node.put("conversationId", feedback.conversationId());
        node.put("rating", feedback.rating().label());
        if (feedback.note() != null) {
            node.put("note", feedback.note());
        }
        feedback.recalledFactIds().forEach(node.putArray("recalledFactIds")::add);
        feedback.skills().forEach(node.putArray("skills")::add);
        node.put("createdAt", feedback.createdAt().toString());
        node.put("updatedAt", feedback.updatedAt().toString());
        return node;
    }

    public static ReplyFeedback read(String json) {
        return read(MAPPER.readTree(json));
    }

    /** Reads what {@link #document} writes. */
    public static ReplyFeedback read(JsonNode node) {
        return new ReplyFeedback(node.path("turnId").asString(), node.path("conversationId").asString(),
                Rating.of(node.path("rating").asString()), node.path("note").isString() ? node.path("note").asString() : null,
                texts(node.path("recalledFactIds")), texts(node.path("skills")),
                Instant.parse(node.path("createdAt").asString()), Instant.parse(node.path("updatedAt").asString()));
    }

    private static List<String> texts(JsonNode list) {
        return list.valueStream().filter(JsonNode::isString).map(JsonNode::asString).toList();
    }
}
