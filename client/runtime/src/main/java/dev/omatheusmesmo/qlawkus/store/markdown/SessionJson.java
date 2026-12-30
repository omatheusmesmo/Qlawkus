package dev.omatheusmesmo.qlawkus.store.markdown;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Maps a session field by field through Jackson's tree model, so no type is found by reflection and a native
 * image needs no registration for it. Instants are ISO-8601 strings and the ttl an ISO-8601 duration, though a
 * whole number of seconds is read too. Unknown fields are ignored; a missing status, lifetime, activity time
 * or binding list takes its default, while a missing id, kind or creation time refuses the record.
 */
public final class SessionJson {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private SessionJson() {
    }

    static String write(Session session) {
        return MAPPER.writeValueAsString(tree(session));
    }

    public static ObjectNode tree(Session session) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("id", session.id());
        node.put("kind", session.kind().name());
        node.put("status", session.status().name());
        node.put("lifetime", session.lifetime().name());
        node.put("ttl", session.ttl() == null ? null : session.ttl().toString());
        node.put("title", session.title());
        node.put("summary", session.summary());
        node.put("summaryAt", text(session.summaryAt()));
        node.put("createdAt", text(session.createdAt()));
        node.put("lastActivityAt", text(session.lastActivityAt()));
        node.put("updatedAt", text(session.updatedAt()));
        node.put("closedAt", text(session.closedAt()));
        node.put("closeReason", session.closeReason());
        ArrayNode bindings = node.putArray("bindings");
        for (SessionBinding binding : session.bindings()) {
            ObjectNode entry = bindings.addObject();
            entry.put("providerId", binding.providerId());
            entry.put("chatId", binding.chatId());
            entry.put("threadId", binding.threadId());
        }
        return node;
    }

    static Session read(String json) {
        return read(MAPPER.readTree(json));
    }

    /** Reads what {@link #tree} writes. */
    public static Session read(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("not a session record");
        }
        String id = node.path("id").asText(null);
        Instant createdAt = instant(node, "createdAt");
        if (id == null || node.path("kind").isMissingNode() || createdAt == null) {
            throw new IllegalArgumentException("a session record needs an id, a kind and a creation time");
        }
        Instant lastActivityAt = instant(node, "lastActivityAt");
        lastActivityAt = lastActivityAt == null ? createdAt : lastActivityAt;
        Instant updatedAt = instant(node, "updatedAt");
        updatedAt = updatedAt == null ? lastActivityAt : updatedAt;
        return new Session(
                id,
                SessionKind.valueOf(node.path("kind").asText()),
                node.hasNonNull("status") ? SessionStatus.valueOf(node.path("status").asText()) : SessionStatus.ACTIVE,
                node.hasNonNull("lifetime") ? Lifetime.valueOf(node.path("lifetime").asText()) : Lifetime.PERSISTENT,
                duration(node.path("ttl")),
                node.path("title").asText(null),
                node.path("summary").asText(null),
                instant(node, "summaryAt"),
                createdAt,
                lastActivityAt,
                updatedAt,
                instant(node, "closedAt"),
                node.path("closeReason").asText(null),
                bindings(node.path("bindings")));
    }

    private static List<SessionBinding> bindings(JsonNode node) {
        List<SessionBinding> bindings = new ArrayList<>();
        if (node.isArray()) {
            for (JsonNode entry : node) {
                bindings.add(new SessionBinding(entry.path("providerId").asText(null),
                        entry.path("chatId").asText(null), entry.path("threadId").asText(null)));
            }
        }
        return bindings;
    }

    private static Duration duration(JsonNode node) {
        if (node.isNumber()) {
            return Duration.ofSeconds(node.asLong());
        }
        return node.isTextual() ? Duration.parse(node.asText()) : null;
    }

    private static Instant instant(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? Instant.parse(value.asText()) : null;
    }

    private static String text(Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
