package dev.omatheusmesmo.qlawkus.store.markdown;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import io.quarkus.logging.Log;

/**
 * File operations for the markdown working-memory backend. Each conversation is an append-only
 * {@code <root>/<memoryId>.jsonl} log; every line is {@code <ISO-8601 instant>\t<message JSON>},
 * where the JSON is langchain4j's {@code ChatMessageSerializer} form. The per-line timestamp lets
 * the episodic consolidator slice a day's messages without a database, and append-only writes
 * preserve the original {@code createdAt} of earlier messages (the consolidator relies on it).
 */
public class MarkdownWorkingMemoryFiles {

    private static final char SEP = '\t';

    private final Path root;

    public MarkdownWorkingMemoryFiles(Path root) {
        this.root = root;
    }

    public record StoredMessage(Instant createdAt, String messageJson) {
    }

    private Path fileFor(String memoryId) {
        Path base = root.normalize();
        Path file = base.resolve(sanitize(memoryId) + ".jsonl").normalize();
        if (!file.startsWith(base)) {
            throw new IllegalArgumentException("memory id escapes its directory");
        }
        return file;
    }

    static String sanitize(String memoryId) {
        return memoryId == null ? "default" : memoryId.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    public List<StoredMessage> read(String memoryId) {
        return readFile(fileFor(memoryId));
    }

    public boolean exists(String memoryId) {
        return Files.isRegularFile(fileFor(memoryId));
    }

    /** Appends new messages with the current timestamp, preserving existing lines. */
    public void append(String memoryId, List<String> messageJsons) {
        appendStored(memoryId, stampNow(messageJsons));
    }

    /** Appends stored messages while preserving each entry's timestamp. */
    public void appendStored(String memoryId, List<StoredMessage> messages) {
        if (messages.isEmpty()) {
            return;
        }
        Path file = fileFor(memoryId);
        try {
            Files.createDirectories(root);
            Files.writeString(file, formatLines(messages), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to append working memory " + memoryId, e);
        }
    }

    /** Rewrites the whole log with the current timestamp (for un-reconciled replacements). */
    public void replace(String memoryId, List<String> messageJsons) {
        replaceStored(memoryId, stampNow(messageJsons));
    }

    /** Rewrites the whole log while preserving each entry's timestamp. */
    public void replaceStored(String memoryId, List<StoredMessage> messages) {
        Path file = fileFor(memoryId);
        try {
            Files.createDirectories(root);
            Files.writeString(file, formatLines(messages), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to write working memory " + memoryId, e);
        }
    }

    private static List<StoredMessage> stampNow(List<String> messageJsons) {
        Instant now = Instant.now();
        return messageJsons.stream().map(json -> new StoredMessage(now, json)).toList();
    }

    private static String formatLines(List<StoredMessage> messages) {
        StringBuilder sb = new StringBuilder();
        for (StoredMessage message : messages) {
            sb.append(message.createdAt()).append(SEP).append(message.messageJson()).append('\n');
        }
        return sb.toString();
    }

    /** Moves the log of {@code from} to {@code to}, replacing nothing: {@code to} must be a fresh id. */
    public void move(String from, String to) {
        try {
            Files.move(fileFor(from), fileFor(to), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to archive working memory " + from, e);
        }
    }

    public void delete(String memoryId) {
        try {
            Files.deleteIfExists(fileFor(memoryId));
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to delete working memory " + memoryId, e);
        }
    }

    public long deleteAll() {
        long total = count();
        try (Stream<Path> files = Files.list(root)) {
            files.filter(p -> p.getFileName().toString().endsWith(".jsonl")).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    throw new UncheckedIOException("Failed to delete " + p, e);
                }
            });
        } catch (NoSuchFileException e) {
            return 0;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to purge working-memory root " + root, e);
        }
        return total;
    }

    public long count() {
        long total = 0;
        for (Path file : allFiles()) {
            total += readFile(file).size();
        }
        return total;
    }

    /** All stored messages across every conversation, for date-range slicing. */
    public List<StoredMessage> readAll() {
        List<StoredMessage> all = new ArrayList<>();
        for (Path file : allFiles()) {
            all.addAll(readFile(file));
        }
        all.sort((a, b) -> a.createdAt().compareTo(b.createdAt()));
        return all;
    }

    /**
     * The conversation ids that have a stored log, i.e. the {@code .jsonl} file stems. Used to
     * reconcile/migrate working memory against another backend. Ids are already in their sanitized
     * on-disk form.
     */
    public List<String> listMemoryIds() {
        return allFiles().stream()
                .map(p -> p.getFileName().toString().replaceFirst("\\.jsonl$", ""))
                .toList();
    }

    private List<Path> allFiles() {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(root)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".jsonl")).toList();
        } catch (IOException e) {
            Log.warnf(e, "Failed to list working-memory root %s", root);
            return List.of();
        }
    }

    private List<StoredMessage> readFile(Path file) {
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        List<StoredMessage> messages = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }
                int tab = line.indexOf(SEP);
                if (tab < 0) {
                    continue;
                }
                Instant createdAt = parseInstant(line.substring(0, tab));
                messages.add(new StoredMessage(createdAt, line.substring(tab + 1)));
            }
        } catch (IOException e) {
            Log.warnf(e, "Failed to read working memory %s", file);
        }
        return messages;
    }

    private static Instant parseInstant(String value) {
        try {
            return Instant.parse(value.strip());
        } catch (RuntimeException e) {
            return Instant.EPOCH;
        }
    }

    public void verifyWritable() {
        WriteProbe.verify(root);
    }
}
