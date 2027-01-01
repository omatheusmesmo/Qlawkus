package dev.omatheusmesmo.qlawkus.autonomy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.store.AtomicFiles;
import dev.omatheusmesmo.qlawkus.usage.SpendGate;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The one switch for all autonomous work, and its only writer. It is reached from the admin endpoint and from the
 * {@code /pause} message, both of which belong to the owner. No tool may take it as a dependency: the model must not be
 * able to end a pause.
 *
 * <p>
 * The state is a file on every backend, because the pause has to work when the database is the incident. A state that
 * cannot be read counts as paused: work that waits too long can be resumed, work that ran against a pause cannot be
 * taken back. {@link #closed()} also covers the spending limit, which ends by itself.
 */
@ApplicationScoped
public class AutonomyPause implements AutonomyGate {

    static final String FILE_NAME = "autonomy.json";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private record State(boolean paused, Instant since, boolean unreadable) {
    }

    private final Path file;
    private final Clock clock;
    private final AgentMeters meters;
    private final Consumer<AutonomyChanged> changes;
    private final BooleanSupplier spent;
    private final Map<AutonomySource, Long> skipped = new ConcurrentHashMap<>();
    private volatile State state;

    @Inject
    public AutonomyPause(AgentConfig agent, AgentMeters meters, Event<AutonomyChanged> changes, SpendGate spending) {
        this(Path.of(agent.state().root(), FILE_NAME), Clock.systemUTC(), meters, changes::fire, spending::holdsBackground);
    }

    AutonomyPause(Path file, Clock clock, AgentMeters meters, Consumer<AutonomyChanged> changes,
            BooleanSupplier spent) {
        this.file = file;
        this.clock = clock;
        this.meters = meters;
        this.changes = changes;
        this.spent = spent;
        this.state = load();
        meters.autonomyPaused(this, pause -> pause.paused() ? 1 : 0);
    }

    @Override
    public boolean paused() {
        return state.paused();
    }

    @Override
    public boolean closed() {
        return paused() || spent.getAsBoolean();
    }

    @Override
    public boolean holds(AutonomySource source) {
        if (!closed()) {
            return false;
        }
        skipped.merge(source, 1L, Long::sum);
        meters.autonomySkipped(source.label());
        Log.debugf("A %s did not start, because of the %s", source.label(), paused() ? "pause" : "spending limit");
        return true;
    }

    public AutonomyStatus status() {
        State current = state;
        Map<String, Long> counts = new TreeMap<>();
        skipped.forEach((source, count) -> counts.put(source.label(), count));
        return new AutonomyStatus(current.paused(), current.since(), current.unreadable(), counts);
    }

    /**
     * Pauses at once, and says whether the pause was saved. When it was not, it holds only until the process ends.
     * Pausing again keeps the time of the first pause.
     */
    public boolean pause() {
        boolean saved;
        boolean changed;
        synchronized (this) {
            State current = state;
            changed = !current.paused();
            if (changed || current.unreadable()) {
                skipped.clear();
                state = new State(true, clock.instant(), false);
            }
            saved = save(state);
        }
        Log.infof("Autonomous work is paused by the owner, saved=%s", saved);
        if (changed) {
            changes.accept(new AutonomyChanged(true));
        }
        return saved;
    }

    /**
     * Lets autonomous work start again, and says whether it does. When the change cannot be saved the pause stays, or the
     * next start would bring it back with nobody knowing. It does nothing when nothing is paused.
     */
    public boolean resume() {
        synchronized (this) {
            if (!state.paused()) {
                return true;
            }
            State running = new State(false, clock.instant(), false);
            if (!save(running)) {
                return false;
            }
            state = running;
        }
        Log.info("Autonomous work is resumed by the owner");
        changes.accept(new AutonomyChanged(false));
        return true;
    }

    private State load() {
        if (Files.notExists(file)) {
            return new State(false, null, false);
        }
        try {
            JsonNode root = JSON.readTree(Files.readString(file));
            return new State(root.required("paused").booleanValue(), Instant.parse(root.required("since").stringValue()),
                    false);
        } catch (IOException | RuntimeException e) {
            Log.warnf(
                    "The autonomy state at %s cannot be read (%s), so autonomous work stays paused until the owner resumes it",
                    file, e.getClass().getSimpleName());
            return new State(true, clock.instant(), true);
        }
    }

    private boolean save(State next) {
        ObjectNode root = JSON.createObjectNode().put("paused", next.paused()).put("since", next.since().toString());
        try {
            AtomicFiles.write(file, JSON.writeValueAsString(root));
            return true;
        } catch (UncheckedIOException e) {
            Log.errorf(e, "Could not save the autonomy state");
            return false;
        }
    }
}
