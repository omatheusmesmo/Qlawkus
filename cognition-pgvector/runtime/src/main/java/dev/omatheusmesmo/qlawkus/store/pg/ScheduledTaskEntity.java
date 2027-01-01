package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import dev.omatheusmesmo.qlawkus.task.ScheduledTask;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import dev.omatheusmesmo.qlawkus.task.TaskRuns;
import dev.omatheusmesmo.qlawkus.task.TaskStatus;
import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Entity
@Table(name = "scheduled_task")
public class ScheduledTaskEntity extends PanacheEntityBase {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Id
    @Column(length = 64)
    public String id;

    @Column(nullable = false)
    public String memoryId;

    @Column(nullable = false)
    public String providerId;

    @Column(nullable = false)
    public String chatId;

    public String threadId;

    @Column(columnDefinition = "TEXT")
    public String task;

    @Column(nullable = false)
    public String cron;

    @Column(nullable = false)
    public boolean oneShot;

    @Column(nullable = false, length = 16)
    public String status;

    @Column(nullable = false)
    public Instant createdAt;

    @Column(name = "crew_template", length = 64)
    public String crewTemplate;

    @Column(name = "crew_values", columnDefinition = "TEXT")
    public String crewValues;

    @Column(name = "run_day")
    public LocalDate runDay;

    @Column(name = "runs_started", nullable = false)
    public int runsStarted;

    @Column(nullable = false)
    public int failures;

    /**
     * A paused task keeps ACTIVE in {@link #status}, because a release that does not know the state cannot load any task
     * when one of them has it.
     */
    @Column(nullable = false)
    public boolean paused;

    void copyFrom(ScheduledTask scheduled) {
        memoryId = scheduled.memoryId();
        providerId = scheduled.destination().providerId();
        chatId = scheduled.destination().chatId();
        threadId = scheduled.destination().threadId();
        task = scheduled.task();
        cron = scheduled.cron();
        oneShot = scheduled.oneShot();
        paused = scheduled.status() == TaskStatus.PAUSED;
        status = (paused ? TaskStatus.ACTIVE : scheduled.status()).name();
        createdAt = scheduled.createdAt();
        crewTemplate = scheduled.crewTemplate();
        crewValues = encodeValues(scheduled.crewValues());
        runDay = scheduled.runs().day();
        runsStarted = scheduled.runs().started();
        failures = scheduled.runs().failures();
    }

    ScheduledTask toTask() {
        return new ScheduledTask(id, memoryId, new TaskDestination(providerId, chatId, threadId), task, cron, oneShot,
                createdAt, paused ? TaskStatus.PAUSED : TaskStatus.valueOf(status), crewTemplate, decodeValues(crewValues),
                new TaskRuns(runDay, runsStarted, failures));
    }

    private static String encodeValues(Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        ObjectNode node = MAPPER.createObjectNode();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            node.put(entry.getKey(), entry.getValue());
        }
        return MAPPER.writeValueAsString(node);
    }

    private static Map<String, String> decodeValues(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        JsonNode node = MAPPER.readTree(raw);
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
}
