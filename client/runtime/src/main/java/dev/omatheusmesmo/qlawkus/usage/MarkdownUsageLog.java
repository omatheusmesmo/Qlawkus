package dev.omatheusmesmo.qlawkus.usage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.AtomicFiles;
import io.quarkus.arc.DefaultBean;
import io.quarkus.logging.Log;

/**
 * File-backed {@link UsageLog}, the default: one small JSON file for each day in {@code usage} under the state root. A file
 * that cannot be read is set aside under another name before its day is written again, so nothing is lost silently.
 */
@DefaultBean
@ApplicationScoped
public class MarkdownUsageLog implements UsageLog {

    static final String DIRECTORY_NAME = "usage";

    private final Path directory;

    @Inject
    public MarkdownUsageLog(AgentConfig config) {
        this(Path.of(config.state().root(), DIRECTORY_NAME));
    }

    public MarkdownUsageLog(Path directory) {
        this.directory = directory;
    }

    @Override
    public synchronized void add(Map<UsageKey, UsageTotals> increments) {
        increments.keySet().stream().map(UsageKey::day).distinct().forEach(day -> {
            SortedMap<UsageKey, UsageTotals> rows = stored(day);
            increments.forEach((key, totals) -> {
                if (key.day().equals(day)) {
                    rows.merge(key, totals, UsageTotals::plus);
                }
            });
            AtomicFiles.write(fileOf(day), UsageJson.write(rows));
        });
    }

    @Override
    public synchronized SortedMap<UsageKey, UsageTotals> between(LocalDate from, LocalDate to) {
        SortedMap<UsageKey, UsageTotals> found = new TreeMap<>();
        from.datesUntil(to.plusDays(1)).forEach(day -> found.putAll(stored(day)));
        return found;
    }

    private SortedMap<UsageKey, UsageTotals> stored(LocalDate day) {
        Path file = fileOf(day);
        if (Files.notExists(file)) {
            return new TreeMap<>();
        }
        try {
            return UsageJson.read(day, Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the usage of " + day, e);
        } catch (RuntimeException e) {
            setAside(file, e);
            return new TreeMap<>();
        }
    }

    private static void setAside(Path file, RuntimeException cause) {
        Path aside = file.resolveSibling(file.getFileName() + ".unreadable");
        try {
            Files.move(file, aside);
            Log.warnf("The usage file %s cannot be read (%s), so it was moved to %s and its day starts again", file,
                    cause.getClass().getSimpleName(), aside.getFileName());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot move the unreadable " + file, e);
        }
    }

    private Path fileOf(LocalDate day) {
        return directory.resolve(day + ".json");
    }
}
