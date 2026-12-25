package dev.omatheusmesmo.qlawkus.store.markdown;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.ledger.DurableTaskState;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.session.SessionIds;
import dev.omatheusmesmo.qlawkus.store.DurableTaskStateStore;
import io.quarkus.arc.DefaultBean;
import io.quarkus.logging.Log;

/**
 * File-backed {@link DurableTaskStateStore}, the default backend. Each session's state is one {@code <id>.json} file
 * in {@code session-state} under {@code qlawkus.agent.state.root}, written through a uniquely named temporary sibling
 * and moved into place, as {@link MarkdownSessionStore} writes its records. Nothing is created until the first save.
 */
@ApplicationScoped
@DefaultBean
public class MarkdownDurableTaskStateStore implements DurableTaskStateStore {

    public static final String DIRECTORY_NAME = "session-state";

    private static final String SUFFIX = ".json";
    private static final String TEMP_PREFIX = ".state-";
    private static final String TEMP_SUFFIX = ".tmp";

    private static final Object WRITES = new Object();

    private final Path directory;

    @Inject
    public MarkdownDurableTaskStateStore(AgentConfig config) {
        this(Path.of(config.state().root(), DIRECTORY_NAME));
    }

    public MarkdownDurableTaskStateStore(Path directory) {
        this.directory = directory;
    }

    @Override
    public Optional<DurableTaskState> find(String sessionId) {
        if (!SessionIds.isStorable(sessionId)) {
            return Optional.empty();
        }
        Path file = fileFor(sessionId);
        return Files.isRegularFile(file) ? read(file) : Optional.empty();
    }

    @Override
    public void save(String sessionId, DurableTaskState state) {
        synchronized (WRITES) {
            write(sessionId, state);
        }
    }

    private void write(String sessionId, DurableTaskState incoming) {
        Path file = fileFor(sessionId);
        DurableTaskState state = incoming.mergedWith(Files.isRegularFile(file) ? read(file).orElse(null) : null);
        Path temp = null;
        try {
            Files.createDirectories(directory);
            temp = Files.createTempFile(directory, TEMP_PREFIX, TEMP_SUFFIX);
            Files.writeString(temp, DurableTaskStateJson.write(state), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            deleteQuietly(temp);
            throw new UncheckedIOException("Cannot save the task state of " + sessionId, e);
        }
    }

    @Override
    public void forget(String sessionId) {
        if (!SessionIds.isStorable(sessionId)) {
            return;
        }
        try {
            Files.deleteIfExists(fileFor(sessionId));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot drop the task state of " + sessionId, e);
        }
    }

    @Override
    public void verifyWritable() {
        WriteProbe.verify(directory);
    }

    private Path fileFor(String sessionId) {
        if (!SessionIds.isStorable(sessionId)) {
            throw new IllegalArgumentException("not a storable session id");
        }
        Path root = directory.normalize();
        Path file = root.resolve(sessionId + SUFFIX).normalize();
        if (!file.startsWith(root)) {
            throw new IllegalArgumentException("not a storable session id");
        }
        return file;
    }

    private static Optional<DurableTaskState> read(Path file) {
        String name = file.getFileName().toString();
        try {
            return Optional.of(DurableTaskStateJson.read(Files.readString(file, StandardCharsets.UTF_8)));
        } catch (IOException | RuntimeException e) {
            Log.warnf("Task state file %s is unreadable, skipping it", name);
            return Optional.empty();
        }
    }

    private static void deleteQuietly(Path file) {
        if (file != null) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException ignored) {
                Log.debugf("Could not remove the temporary task state file %s", file.getFileName());
            }
        }
    }
}
