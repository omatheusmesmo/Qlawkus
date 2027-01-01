package dev.omatheusmesmo.qlawkus.store.markdown;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import dev.omatheusmesmo.qlawkus.task.ScheduledTask;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import dev.omatheusmesmo.qlawkus.task.TaskRuns;
import dev.omatheusmesmo.qlawkus.task.TaskStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Maps a stored task field by field through Jackson's tree model, so no type is found by reflection
 * and a native image needs no registration for it. The layout is the one the reflective mapper
 * wrote: an ISO-8601 instant and the status by name.
 */
public final class ScheduledTaskJson {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private ScheduledTaskJson() {
    }

    static String write(ScheduledTask task) {
        return MAPPER.writeValueAsString(tree(task));
    }

    public static ObjectNode tree(ScheduledTask task) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("id", task.id());
        node.put("memoryId", task.memoryId());
        TaskDestination destination = task.destination();
        if (destination == null) {
            node.putNull("destination");
        } else {
            ObjectNode destinationNode = node.putObject("destination");
            destinationNode.put("providerId", destination.providerId());
            destinationNode.put("chatId", destination.chatId());
            destinationNode.put("threadId", destination.threadId());
        }
        node.put("task", task.task());
        node.put("cron", task.cron());
        node.put("oneShot", task.oneShot());
        node.put("createdAt", task.createdAt() == null ? null : task.createdAt().toString());
        node.put("status", task.status() == null ? null : task.status().name());
        node.put("crewTemplate", task.crewTemplate());
        ObjectNode valuesNode = node.putObject("crewValues");
        for (Map.Entry<String, String> entry : task.crewValues().entrySet()) {
            valuesNode.put(entry.getKey(), entry.getValue());
        }
        TaskRuns runs = task.runs();
        ObjectNode runsNode = node.putObject("runs");
        runsNode.put("day", runs.day() == null ? null : runs.day().toString());
        runsNode.put("started", runs.started());
        runsNode.put("failures", runs.failures());
        return node;
    }

    static ScheduledTask read(String json) {
        return read(MAPPER.readTree(json));
    }

    /** Reads what {@link #tree} writes. */
    public static ScheduledTask read(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("not a task record");
        }
        JsonNode destination = node.path("destination");
        return new ScheduledTask(
                node.path("id").asText(null),
                node.path("memoryId").asText(null),
                destination.isObject()
                        ? new TaskDestination(destination.path("providerId").asText(null),
                                destination.path("chatId").asText(null), destination.path("threadId").asText(null))
                        : null,
                node.path("task").asText(null),
                node.path("cron").asText(null),
                node.path("oneShot").asBoolean(false),
                instant(node.path("createdAt")),
                status(node.path("status")),
                node.path("crewTemplate").asText(null),
                readValues(node.path("crewValues")),
                readRuns(node.path("runs")));
    }

    private static TaskRuns readRuns(JsonNode node) {
        JsonNode day = node.path("day");
        return new TaskRuns(day.isTextual() ? LocalDate.parse(day.asText()) : null, node.path("started").asInt(0),
                node.path("failures").asInt(0));
    }

    private static Map<String, String> readValues(JsonNode node) {
        if (!node.isObject() || node.isEmpty()) {
            return Map.of();
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : node.properties()) {
            if (entry.getValue().isTextual()) {
                values.put(entry.getKey(), entry.getValue().asText());
            }
        }
        return values;
    }

    private static Instant instant(JsonNode node) {
        return node.isTextual() ? Instant.parse(node.asText()) : null;
    }

    private static TaskStatus status(JsonNode node) {
        return node.isTextual() ? TaskStatus.valueOf(node.asText()) : null;
    }
}
