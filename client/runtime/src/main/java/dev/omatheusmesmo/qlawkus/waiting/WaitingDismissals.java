package dev.omatheusmesmo.qlawkus.waiting;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.AtomicFiles;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Keys the owner dismissed from the waiting list. The file is read and written through the Jackson
 * tree model. An unreadable file counts as empty, so a damaged acknowledgement never hides a wait.
 */
@ApplicationScoped
public class WaitingDismissals {

    static final String DIRECTORY = "waiting";
    static final String FILE = "dismissed.json";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Path file;
    private Set<String> keys;

    @Inject
    public WaitingDismissals(AgentConfig config) {
        this(Path.of(config.state().root(), DIRECTORY));
    }

    public WaitingDismissals(Path directory) {
        this.file = directory.resolve(FILE);
        this.keys = load();
    }

    public synchronized boolean contains(String key) {
        return keys.contains(key);
    }

    public synchronized void add(String key) {
        if (keys.add(key)) {
            write();
        }
    }

    /**
     * Drops the keys the sources no longer produce, so the file stays as small as the list. Call it only when every
     * source answered: the items of one that failed are missing from {@code live} and would come back.
     */
    public synchronized void retain(Set<String> live) {
        if (keys.retainAll(live)) {
            write();
        }
    }

    private Set<String> load() {
        if (!Files.isRegularFile(file)) {
            return new LinkedHashSet<>();
        }
        try {
            JsonNode root = JSON.readTree(Files.readString(file, StandardCharsets.UTF_8));
            Set<String> loaded = new LinkedHashSet<>();
            root.path("keys").forEach(node -> {
                if (node.isString() && !node.asString("").isBlank()) {
                    loaded.add(node.asString(""));
                }
            });
            return loaded;
        } catch (IOException | RuntimeException e) {
            Log.warnf("Waiting dismissals at %s cannot be read (%s)", file, e.getClass().getSimpleName());
            return new LinkedHashSet<>();
        }
    }

    private void write() {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode array = root.putArray("keys");
        keys.forEach(array::add);
        AtomicFiles.write(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root));
    }
}
