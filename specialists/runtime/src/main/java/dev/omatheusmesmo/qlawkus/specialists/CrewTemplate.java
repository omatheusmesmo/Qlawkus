package dev.omatheusmesmo.qlawkus.specialists;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

import io.quarkus.runtime.annotations.RegisterForReflection;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A reusable crew plan stored in {@code crew-templates.json}. Model proposals always start as unconfirmed
 * drafts ({@code confirmed == false}) and can run only after the owner confirms them.
 */
@RegisterForReflection
public record CrewTemplate(
        String id,
        String title,
        List<CrewTemplateTask> tasks,
        List<String> placeholders,
        boolean confirmed,
        boolean unattended,
        Instant createdAt,
        Instant updatedAt,
        Instant confirmedAt) {

    private static final JsonMapper CANONICAL_JSON = JsonMapper.builder().build();

    public CrewTemplate {
        tasks = tasks == null ? List.of() : List.copyOf(tasks);
        placeholders = placeholders == null ? List.of() : List.copyOf(placeholders);
    }

    public CrewTemplate(
            String id,
            String title,
            List<CrewTemplateTask> tasks,
            List<String> placeholders,
            boolean confirmed,
            Instant createdAt,
            Instant updatedAt,
            Instant confirmedAt) {
        this(id, title, tasks, placeholders, confirmed, false, createdAt, updatedAt, confirmedAt);
    }

    CrewTemplate confirm(Instant at) {
        return new CrewTemplate(id, title, tasks, placeholders, true, unattended, createdAt, at, at);
    }

    /** Canonical SHA-256 digest of the plan fields used to detect edits before an approval completes. */
    String digest() {
        ObjectNode root = CANONICAL_JSON.createObjectNode();
        root.put("id", id);
        root.put("title", title);
        root.put("unattended", unattended);
        ArrayNode placeholderNodes = root.putArray("placeholders");
        placeholders.forEach(placeholderNodes::add);
        ArrayNode taskNodes = root.putArray("tasks");
        for (CrewTemplateTask task : tasks) {
            ObjectNode entry = taskNodes.addObject();
            entry.put("name", task.name());
            entry.put("brief", task.brief());
            entry.put("access", task.access().name());
            ArrayNode tools = entry.putArray("tools");
            task.tools().forEach(tools::add);
            entry.put("model", task.model().name());
            ArrayNode after = entry.putArray("after");
            task.after().forEach(after::add);
            entry.put("requiresSuccess", task.requiresSuccess());
            if (task.worktree() != null) {
                entry.put("worktree", task.worktree());
            }
            if (task.specialist() != null) {
                entry.put("specialist", task.specialist());
            }
        }
        try {
            byte[] encoded = CANONICAL_JSON.writeValueAsBytes(root);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(encoded));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 unavailable", failure);
        }
    }
}
