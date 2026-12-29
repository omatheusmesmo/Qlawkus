package dev.omatheusmesmo.qlawkus.ops.security;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What the owner acknowledged, in {@code security/acknowledgements.json} under the state root. It goes through the
 * Jackson tree model, so it needs no reflection in a native image. The admin API is the only writer and no tool reaches
 * it. A file that cannot be read counts as empty: the findings then warn again, which is the safe side.
 */
@ApplicationScoped
class SecurityAcknowledgements {

    private static final String DIRECTORY = "security";
    private static final String FILE_NAME = "acknowledgements.json";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Path file;
    private final Map<String, SecurityAcknowledgement> known;

    @Inject
    SecurityAcknowledgements(AgentConfig agent) {
        this(Path.of(agent.state().root(), DIRECTORY, FILE_NAME));
    }

    SecurityAcknowledgements(Path file) {
        this.file = file;
        this.known = load(file);
    }

    synchronized SecurityAcknowledgement of(String check) {
        return known.get(check);
    }

    synchronized void put(String check, SecurityAcknowledgement acknowledgement) {
        Map<String, SecurityAcknowledgement> next = new TreeMap<>(known);
        next.put(check, acknowledgement);
        save(next);
    }

    synchronized boolean remove(String check) {
        if (!known.containsKey(check)) {
            return false;
        }
        Map<String, SecurityAcknowledgement> next = new TreeMap<>(known);
        next.remove(check);
        save(next);
        return true;
    }

    private void save(Map<String, SecurityAcknowledgement> next) {
        ObjectNode root = JSON.createObjectNode();
        next.forEach((check, acknowledgement) -> root.putObject(check)
                .put("state", acknowledgement.state())
                .put("reason", acknowledgement.reason())
                .put("by", acknowledgement.by())
                .put("at", acknowledgement.at().toString()));
        Path temp = file.resolveSibling(FILE_NAME + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(temp, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root));
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write the acknowledgements at " + file, e);
        }
        known.clear();
        known.putAll(next);
    }

    private static Map<String, SecurityAcknowledgement> load(Path file) {
        Map<String, SecurityAcknowledgement> loaded = new TreeMap<>();
        if (!Files.isRegularFile(file)) {
            return loaded;
        }
        try {
            JsonNode root = JSON.readTree(Files.readString(file));
            root.properties().forEach(entry -> loaded.put(entry.getKey(), new SecurityAcknowledgement(
                    entry.getValue().path("state").stringValue(), entry.getValue().path("reason").stringValue(),
                    entry.getValue().path("by").stringValue(),
                    Instant.parse(entry.getValue().path("at").stringValue()))));
            return loaded;
        } catch (IOException | RuntimeException e) {
            Log.warnf("The security acknowledgements at %s cannot be read (%s), so every finding warns again", file,
                    e.getClass().getSimpleName());
            return new TreeMap<>();
        }
    }
}
