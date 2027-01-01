package dev.omatheusmesmo.qlawkus.triggers;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.AtomicFiles;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Remembers the last 256 {@code X-GitHub-Delivery} ids per trigger in {@code triggers/<name>.deliveries.json}.
 * Writes use Jackson's tree model and replace the file atomically before a turn starts, so a redelivery never
 * runs twice, including after a restart.
 */
@ApplicationScoped
public class GithubDeliveryLog {

    public static final String DIRECTORY_NAME = "triggers";
    public static final int MAX_DELIVERIES = 256;
    static final int MAX_DELIVERY_ID_LENGTH = 128;

    private static final String SUFFIX = ".deliveries.json";
    private static final Pattern SAFE_NAME = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Path directory;
    private final Map<String, Object> locks = new ConcurrentHashMap<>();
    private final Map<String, LinkedHashSet<String>> cache = new ConcurrentHashMap<>();

    @Inject
    public GithubDeliveryLog(AgentConfig agent) {
        this(Path.of(agent.state().root(), DIRECTORY_NAME));
    }

    GithubDeliveryLog(Path directory) {
        this.directory = directory;
    }

    public boolean seen(String triggerName, String deliveryId) {
        Object lock = locks.computeIfAbsent(triggerName, key -> new Object());
        synchronized (lock) {
            return loaded(triggerName).contains(deliveryId);
        }
    }

    /**
     * Persists {@code deliveryId} before returning {@code true}. Returns {@code false} when it was already
     * recorded. Fails with {@code UncheckedIOException} if the file cannot be written so no turn runs unrecorded.
     */
    public boolean claim(String triggerName, String deliveryId) {
        Path file = fileFor(triggerName);
        Object lock = locks.computeIfAbsent(triggerName, key -> new Object());
        synchronized (lock) {
            LinkedHashSet<String> current = loaded(triggerName);
            if (current.contains(deliveryId)) {
                return false;
            }
            LinkedHashSet<String> next = new LinkedHashSet<>(current);
            next.add(deliveryId);
            while (next.size() > MAX_DELIVERIES) {
                next.removeFirst();
            }
            write(file, next);
            cache.put(triggerName, next);
            return true;
        }
    }

    Path fileFor(String triggerName) {
        if (triggerName == null || triggerName.contains("..") || !SAFE_NAME.matcher(triggerName).matches()) {
            throw new IllegalArgumentException("not a safe trigger name");
        }
        Path base = directory.normalize();
        Path file = base.resolve(triggerName + SUFFIX).normalize();
        if (!file.startsWith(base)) {
            throw new IllegalArgumentException("not a safe trigger name");
        }
        return file;
    }

    private LinkedHashSet<String> loaded(String triggerName) {
        LinkedHashSet<String> cached = cache.get(triggerName);
        if (cached != null) {
            return cached;
        }
        LinkedHashSet<String> read = read(fileFor(triggerName));
        cache.put(triggerName, read);
        return read;
    }

    private static LinkedHashSet<String> read(Path file) {
        if (Files.notExists(file)) {
            return new LinkedHashSet<>();
        }
        try {
            JsonNode root = JSON.readTree(Files.readString(file, StandardCharsets.UTF_8));
            JsonNode array = root.path("deliveries");
            if (!array.isArray()) {
                throw new IllegalArgumentException("deliveries must be an array");
            }
            LinkedHashSet<String> ids = new LinkedHashSet<>();
            for (JsonNode entry : array) {
                if (entry.isString() && !entry.stringValue().isBlank()) {
                    ids.add(entry.stringValue());
                }
            }
            while (ids.size() > MAX_DELIVERIES) {
                ids.removeFirst();
            }
            return ids;
        } catch (IOException | RuntimeException e) {
            Log.warnf("GitHub delivery log %s is unreadable (%s), starting empty", file.getFileName(),
                    e.getClass().getSimpleName());
            return new LinkedHashSet<>();
        }
    }

    private static void write(Path file, LinkedHashSet<String> ids) {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode array = root.putArray("deliveries");
        for (String id : ids) {
            array.add(id);
        }
        AtomicFiles.write(file, JSON.writeValueAsString(root));
    }
}
