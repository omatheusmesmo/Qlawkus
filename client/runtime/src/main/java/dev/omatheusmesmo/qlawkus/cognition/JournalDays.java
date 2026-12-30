package dev.omatheusmesmo.qlawkus.cognition;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.markdown.WriteProbe;
import io.quarkus.logging.Log;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What the episodic consolidator did for each day: {@code ok} when a journal was written, {@code empty} when the
 * day had no messages, {@code failed} with the class of the cause when summarizing it did not work. A failed day
 * has no journal, so without this record nothing would say so and nothing would try again.
 *
 * <p>
 * It is bookkeeping about a job, not memory, so it lives in one JSON file under the agent state root whatever
 * the cognition backend is, and needs no table. The file is read and written through the Jackson tree model (no
 * reflection in a native image) and replaced with an atomic move where the filesystem has one, a plain move
 * where it does not (some network mounts), so a crash there can leave a truncated file. A file that cannot be parsed is treated
 * as empty with
 * a warning, and one entry that cannot be read is skipped without dropping the others: the consolidator would
 * then try those days again, which is the safe direction.
 *
 * <p>
 * A failed day is retried on the next runs, at most {@link #MAX_ATTEMPTS} times in all; after that it stays
 * {@code failed} and visible, and is no longer retried by itself. Records other than {@code failed} are dropped
 * after {@link #KEEP_DAYS} days.
 */
@ApplicationScoped
public class JournalDays {

    public static final int MAX_ATTEMPTS = 3;
    public static final int KEEP_DAYS = 60;
    public static final String DIRECTORY = "journal";
    static final String FILE_NAME = "days.json";
    private static final int VERSION = 1;
    private static final ObjectMapper JSON = new ObjectMapper();

    /** The three states a day can be in. */
    public enum Outcome {
        OK,
        EMPTY,
        FAILED;

        String label() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Outcome parse(String label) {
            for (Outcome outcome : values()) {
                if (outcome.label().equals(label)) {
                    return outcome;
                }
            }
            throw new IllegalArgumentException("unknown outcome " + label);
        }
    }

    /** One day's record; {@code error} is the root cause class of a failed day and empty otherwise. */
    public record Day(LocalDate date, Outcome outcome, String error, int attempts, Instant updatedAt) {
    }

    private final Path file;

    @Inject
    public JournalDays(AgentConfig config) {
        this(Path.of(config.state().root(), DIRECTORY));
    }

    public JournalDays(Path directory) {
        this.file = directory.resolve(FILE_NAME);
    }

    /**
     * Records what happened to {@code date}. A failure adds one attempt to the ones already made for that day;
     * any other outcome starts the count again.
     */
    public synchronized void record(LocalDate date, Outcome outcome, String error) {
        Map<LocalDate, Day> days = load();
        Day previous = days.get(date);
        int attempts = outcome == Outcome.FAILED ? (previous == null ? 0 : previous.attempts()) + 1 : 0;
        days.put(date, new Day(date, outcome, outcome == Outcome.FAILED ? error : "", attempts, Instant.now()));
        Instant oldest = Instant.now().minus(KEEP_DAYS, ChronoUnit.DAYS);
        days.values().removeIf(day -> day.outcome() != Outcome.FAILED && day.updatedAt().isBefore(oldest));
        save(days);
    }

    public synchronized Optional<Day> find(LocalDate date) {
        return Optional.ofNullable(load().get(date));
    }

    /** Every day whose summary failed, oldest first, including those no longer retried. */
    public synchronized List<Day> failed() {
        return load().values().stream()
                .filter(day -> day.outcome() == Outcome.FAILED)
                .sorted(Comparator.comparing(Day::date))
                .toList();
    }

    /** The failed days still within their attempts, oldest first. */
    public synchronized List<LocalDate> toRetry() {
        return failed().stream().filter(day -> day.attempts() < MAX_ATTEMPTS).map(Day::date).toList();
    }

    /** Proves a write can be made without leaving anything behind. Throws when it cannot. */
    public void verifyWritable() {
        WriteProbe.verify(file.getParent());
    }

    private Map<LocalDate, Day> load() {
        Map<LocalDate, Day> days = new TreeMap<>();
        if (!Files.isRegularFile(file)) {
            return days;
        }
        JsonNode root;
        try {
            root = JSON.readTree(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | JacksonException e) {
            Log.warnf("The journal day record at %s cannot be read, so every day will be tried again (%s)", file,
                    e.getClass().getSimpleName());
            return days;
        }
        for (JsonNode node : root.path("days")) {
            try {
                LocalDate date = LocalDate.parse(node.path("date").asString(""));
                days.put(date, new Day(date, Outcome.parse(node.path("outcome").asString("")),
                        node.path("error").asString(""), node.path("attempts").asInt(0),
                        Instant.parse(node.path("updatedAt").asString(""))));
            } catch (RuntimeException e) {
                Log.warnf("A journal day record at %s cannot be read and is skipped (%s)", file,
                        e.getClass().getSimpleName());
            }
        }
        return days;
    }

    private void save(Map<LocalDate, Day> days) {
        ObjectNode root = JSON.createObjectNode();
        root.put("version", VERSION);
        List<Day> ordered = new ArrayList<>(days.values());
        ordered.forEach(day -> {
            ObjectNode node = root.withArray("days").addObject();
            node.put("date", day.date().toString());
            node.put("outcome", day.outcome().label());
            node.put("error", day.error());
            node.put("attempts", day.attempts());
            node.put("updatedAt", day.updatedAt().toString());
        });
        Path temp = file.resolveSibling(FILE_NAME + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(temp, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root),
                    StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write the journal day record at " + file, e);
        }
    }
}
