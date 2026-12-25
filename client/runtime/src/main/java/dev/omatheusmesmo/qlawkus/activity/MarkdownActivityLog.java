package dev.omatheusmesmo.qlawkus.activity;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.markdown.WriteProbe;
import io.quarkus.arc.DefaultBean;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Default file-backed {@link ActivityLog}: one bounded JSONL file per UTC day under
 * {@code <qlawkus.agent.state.root>/activity/}. Daily files older than the configured retention
 * window are pruned automatically on write.
 */
@DefaultBean
@ApplicationScoped
public class MarkdownActivityLog implements ActivityLog {

    public static final String DIRECTORY_NAME = "activity";
    public static final int DEFAULT_MAX_ENTRIES_PER_DAY = 1000;
    public static final int MIN_RETENTION_DAYS = 1;
    public static final int MAX_RETENTION_DAYS = 365;

    private static final String SUFFIX = ".jsonl";
    private static final String TEMP_SUFFIX = ".tmp";
    private static final Comparator<ActivityEntry> NEWEST_FIRST =
            Comparator.comparing(ActivityEntry::when).reversed();

    private final Path directory;
    private final int retentionDays;
    private final int maxEntriesPerDay;
    private final Clock clock;

    @Inject
    public MarkdownActivityLog(AgentConfig agentConfig, ActivityConfig activityConfig) {
        this(Path.of(agentConfig.state().root(), DIRECTORY_NAME), activityConfig.retentionDays(),
                DEFAULT_MAX_ENTRIES_PER_DAY, Clock.systemUTC());
    }

    public MarkdownActivityLog(Path directory, int retentionDays, int maxEntriesPerDay, Clock clock) {
        this.directory = Objects.requireNonNull(directory, "directory must not be null");
        this.retentionDays = Math.clamp(retentionDays, MIN_RETENTION_DAYS, MAX_RETENTION_DAYS);
        this.maxEntriesPerDay = Math.max(1, maxEntriesPerDay);
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public synchronized void record(ActivityEntry entry) {
        Objects.requireNonNull(entry, "entry must not be null");
        LocalDate day = LocalDate.ofInstant(entry.when(), ZoneOffset.UTC);
        Path file = fileFor(day);
        String line = ActivityEntryJson.write(entry);
        try {
            Files.createDirectories(directory);
            appendBounded(file, line);
            pruneExpired();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot record activity entry", e);
        }
    }

    @Override
    public synchronized List<ActivityEntry> recent(ActivityQuery query) {
        ActivityQuery effective = query == null ? ActivityQuery.all(ActivityQuery.DEFAULT_LIMIT) : query;
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        List<Path> dayFiles = listDayFilesDescending();
        List<ActivityEntry> matches = new ArrayList<>(Math.min(effective.limit(), 64));
        for (Path file : dayFiles) {
            List<ActivityEntry> dayEntries = readDayFileNewestFirst(file);
            for (ActivityEntry entry : dayEntries) {
                if (matches(entry, effective)) {
                    matches.add(entry);
                    if (matches.size() >= effective.limit()) {
                        return List.copyOf(matches);
                    }
                }
            }
        }
        return List.copyOf(matches);
    }

    @Override
    public void verifyWritable() {
        WriteProbe.verify(directory);
    }

    private void appendBounded(Path file, String line) throws IOException {
        if (!Files.isRegularFile(file)) {
            Files.writeString(file, line + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return;
        }
        List<String> existing = Files.readAllLines(file, StandardCharsets.UTF_8);
        if (existing.size() < maxEntriesPerDay) {
            Files.writeString(file, line + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return;
        }
        int keepFrom = Math.max(0, existing.size() - (maxEntriesPerDay - 1));
        List<String> bounded = new ArrayList<>(maxEntriesPerDay);
        for (int i = keepFrom; i < existing.size(); i++) {
            String prior = existing.get(i);
            if (!prior.isBlank()) {
                bounded.add(prior);
            }
        }
        bounded.add(line);
        Path temp = file.resolveSibling(file.getFileName() + TEMP_SUFFIX);
        Files.writeString(temp, String.join("\n", bounded) + "\n", StandardCharsets.UTF_8);
        try {
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void pruneExpired() {
        LocalDate cutoff = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).minusDays(retentionDays);
        for (Path file : listDayFilesDescending()) {
            Optional<LocalDate> day = parseDay(file);
            if (day.isPresent() && day.get().isBefore(cutoff)) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException e) {
                    Log.warnf("Could not delete expired activity file %s (%s)", file.getFileName(),
                            e.getClass().getSimpleName());
                }
            }
        }
    }

    private List<Path> listDayFilesDescending() {
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(Files::isRegularFile)
                    .filter(path -> parseDay(path).isPresent())
                    .sorted(Comparator.comparing((Path path) -> parseDay(path).orElseThrow()).reversed())
                    .toList();
        } catch (IOException e) {
            Log.warnf("Cannot list activity files at %s (%s)", directory, e.getClass().getSimpleName());
            return List.of();
        }
    }

    private List<ActivityEntry> readDayFileNewestFirst(Path file) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            Log.warnf("Cannot read activity file %s (%s)", file.getFileName(), e.getClass().getSimpleName());
            return List.of();
        }
        List<ActivityEntry> parsed = new ArrayList<>(lines.size());
        for (int i = lines.size() - 1; i >= 0; i--) {
            String line = lines.get(i);
            if (line.isBlank()) {
                continue;
            }
            try {
                parsed.add(ActivityEntryJson.read(line));
            } catch (RuntimeException e) {
                Log.warnf("Skipping unreadable activity line in %s (%s)", file.getFileName(),
                        e.getClass().getSimpleName());
            }
        }
        parsed.sort(NEWEST_FIRST);
        return parsed;
    }

    private static boolean matches(ActivityEntry entry, ActivityQuery query) {
        if (query.kind() != null && entry.kind() != query.kind()) {
            return false;
        }
        return query.outcome() == null || query.outcome().equals(entry.outcome());
    }

    private Path fileFor(LocalDate day) {
        return directory.resolve(day + SUFFIX);
    }

    private static Optional<LocalDate> parseDay(Path file) {
        String name = file.getFileName().toString();
        if (!name.endsWith(SUFFIX)) {
            return Optional.empty();
        }
        String stem = name.substring(0, name.length() - SUFFIX.length());
        try {
            return Optional.of(LocalDate.parse(stem));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
