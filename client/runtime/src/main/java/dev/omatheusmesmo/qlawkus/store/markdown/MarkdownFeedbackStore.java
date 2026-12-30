package dev.omatheusmesmo.qlawkus.store.markdown;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.TurnId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.feedback.FeedbackQuery;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import io.quarkus.arc.DefaultBean;
import io.quarkus.logging.Log;

/**
 * File-backed {@link FeedbackStore}, the default backend. Each mark is one {@code <turnId>.json} file in {@code feedback}
 * under {@code qlawkus.agent.state.root}, written to a temporary sibling and moved into place. A file that cannot be read
 * is skipped with a warning.
 */
@ApplicationScoped
@DefaultBean
public class MarkdownFeedbackStore implements FeedbackStore {

    public static final String DIRECTORY_NAME = "feedback";

    private static final String SUFFIX = ".json";
    private static final Comparator<ReplyFeedback> LAST_CHANGED_FIRST = Comparator
            .comparing(ReplyFeedback::updatedAt).reversed().thenComparing(ReplyFeedback::turnId);

    private final Path directory;

    @Inject
    public MarkdownFeedbackStore(AgentConfig config) {
        this(Path.of(config.state().root(), DIRECTORY_NAME));
    }

    public MarkdownFeedbackStore(Path directory) {
        this.directory = directory;
    }

    @Override
    public Optional<ReplyFeedback> find(String turnId) {
        return TurnId.isValid(turnId) ? read(fileFor(turnId)) : Optional.empty();
    }

    @Override
    public Map<String, ReplyFeedback> findAll(Collection<String> turnIds) {
        Map<String, ReplyFeedback> found = new LinkedHashMap<>();
        turnIds.forEach(id -> find(id).ifPresent(feedback -> found.put(id, feedback)));
        return found;
    }

    @Override
    public List<ReplyFeedback> list(FeedbackQuery query) {
        return listAll().stream().filter(query::matches).limit(query.limit()).toList();
    }

    @Override
    public List<ReplyFeedback> listAll() {
        return all().stream().sorted(LAST_CHANGED_FIRST).toList();
    }

    @Override
    public void save(ReplyFeedback feedback) {
        Path file = fileFor(feedback.turnId());
        try {
            Files.createDirectories(directory);
            Path temp = Files.createTempFile(directory, ".feedback-", ".tmp");
            try {
                Files.writeString(temp, ReplyFeedbackJson.write(feedback));
                move(temp, file);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot save the feedback on turn " + feedback.turnId(), e);
        }
    }

    @Override
    public boolean delete(String turnId) {
        return TurnId.isValid(turnId) && delete(fileFor(turnId));
    }

    @Override
    public void deleteByConversation(String conversationId) {
        all().stream().filter(feedback -> feedback.conversationId().equals(conversationId))
                .forEach(feedback -> delete(feedback.turnId()));
    }

    /** Also deletes the files that cannot be read, which may still hold what the owner wrote. */
    @Override
    public void purgeAll() {
        files().forEach(MarkdownFeedbackStore::delete);
    }

    @Override
    public void verifyWritable() {
        WriteProbe.verify(directory);
    }

    private List<ReplyFeedback> all() {
        return files().stream().flatMap(file -> read(file).stream()).toList();
    }

    private List<Path> files() {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(file -> file.getFileName().toString().endsWith(SUFFIX)).toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot list the feedback on replies", e);
        }
    }

    /** Named after the parsed id, never after the text that came in, so no id leads outside the folder. */
    private Path fileFor(String turnId) {
        return directory.resolve(UUID.fromString(turnId) + SUFFIX);
    }

    private static void move(Path temp, Path file) throws IOException {
        try {
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static boolean delete(Path file) {
        try {
            return Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot delete the feedback in " + file.getFileName(), e);
        }
    }

    private static Optional<ReplyFeedback> read(Path file) {
        try {
            return Optional.of(ReplyFeedbackJson.read(Files.readString(file)));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException | RuntimeException e) {
            Log.warnf("Feedback file %s is unreadable, skipping it", file.getFileName());
            return Optional.empty();
        }
    }
}
