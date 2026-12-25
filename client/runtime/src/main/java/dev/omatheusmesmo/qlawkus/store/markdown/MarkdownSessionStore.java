package dev.omatheusmesmo.qlawkus.store.markdown;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionIds;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import io.quarkus.arc.DefaultBean;
import io.quarkus.logging.Log;

/**
 * File-backed {@link SessionStore}, the default backend. Each session is one {@code <id>.json} file in
 * {@code sessions} under {@code qlawkus.agent.state.root}, written to a uniquely named temporary sibling and
 * moved into place, so a crash mid-write keeps the previous copy and two stores over one directory never share
 * a temporary file. Nothing is created until the first save: a read of an absent directory is empty.
 *
 * <p>
 * The id is the file name, so it is checked against {@link SessionIds} before any path is built, and a file
 * whose record names another id is skipped with a warning that names only the file, like an unreadable one.
 */
@ApplicationScoped
@DefaultBean
public class MarkdownSessionStore implements SessionStore {

    public static final String DIRECTORY_NAME = "sessions";

    private static final String SUFFIX = ".json";
    private static final String TEMP_PREFIX = ".session-";
    private static final String TEMP_SUFFIX = ".tmp";

    private final Path directory;

    @Inject
    public MarkdownSessionStore(AgentConfig config) {
        this(Path.of(config.state().root(), DIRECTORY_NAME));
    }

    public MarkdownSessionStore(Path directory) {
        this.directory = directory;
    }

    @Override
    public synchronized void save(Session session) {
        Path file = fileFor(session.id());
        if (Files.isRegularFile(file)
                && read(file).filter(saved -> saved.updatedAt().isAfter(session.updatedAt())).isPresent()) {
            return;
        }
        Path temp = null;
        try {
            Files.createDirectories(directory);
            temp = Files.createTempFile(directory, TEMP_PREFIX, TEMP_SUFFIX);
            Files.writeString(temp, SessionJson.write(session), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            deleteQuietly(temp);
            throw new UncheckedIOException("Cannot save session " + session.id(), e);
        }
    }

    @Override
    public Optional<Session> findRecorded(String id) {
        if (!SessionIds.isStorable(id)) {
            return Optional.empty();
        }
        Path file = fileFor(id);
        return Files.isRegularFile(file) ? read(file) : Optional.empty();
    }

    @Override
    public List<Session> list(SessionStatus... statuses) {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        Set<SessionStatus> wanted = statuses.length == 0
                ? EnumSet.allOf(SessionStatus.class)
                : EnumSet.copyOf(List.of(statuses));
        List<Path> files;
        try (Stream<Path> listing = Files.list(directory)) {
            files = listing
                    .filter(file -> file.getFileName().toString().endsWith(SUFFIX))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot list the sessions", e);
        }
        return files.stream()
                .map(MarkdownSessionStore::read)
                .flatMap(Optional::stream)
                .filter(session -> wanted.contains(session.status()))
                .sorted(Session.MOST_RECENT_FIRST)
                .toList();
    }

    @Override
    public void forgetRecorded(String id) {
        if (!SessionIds.isStorable(id)) {
            return;
        }
        try {
            Files.deleteIfExists(fileFor(id));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot drop session " + id, e);
        }
    }

    @Override
    public void verifyWritable() {
        WriteProbe.verify(directory);
    }

    private Path fileFor(String id) {
        if (!SessionIds.isStorable(id)) {
            throw new IllegalArgumentException("not a storable session id");
        }
        Path root = directory.normalize();
        Path file = root.resolve(id + SUFFIX).normalize();
        if (!file.startsWith(root)) {
            throw new IllegalArgumentException("not a storable session id");
        }
        return file;
    }

    private static Optional<Session> read(Path file) {
        String name = file.getFileName().toString();
        String id = name.substring(0, name.length() - SUFFIX.length());
        try {
            Session session = SessionJson.read(Files.readString(file, StandardCharsets.UTF_8));
            if (!SessionIds.isStorable(id) || !id.equals(session.id())) {
                throw new IOException("the record does not belong to its file name");
            }
            return Optional.of(session);
        } catch (IOException | RuntimeException e) {
            Log.warnf("Session file %s is unreadable, skipping it", name);
            return Optional.empty();
        }
    }

    private static void deleteQuietly(Path file) {
        if (file != null) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException ignored) {
                Log.debugf("Could not remove the temporary session file %s", file.getFileName());
            }
        }
    }
}
