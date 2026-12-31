package dev.omatheusmesmo.qlawkus.cognition.review;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.store.AtomicFiles;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/**
 * The pairs of facts that contradict each other, in one file under the state root whatever the backend is. It holds the
 * ids and never the text. A pair stays after the owner said that both facts are right, so nobody asks again. A fact that
 * is corrected gets another id, so its pairs are over by themselves. A file that cannot be read counts as empty: the
 * review then finds the pairs again.
 */
@ApplicationScoped
public class FactContradictions {

    static final String FILE_NAME = "fact-contradictions.json";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Two facts, in the order of their ids. */
    public record Pair(String one, String other) {

        static Pair of(String id, String another) {
            return id.compareTo(another) <= 0 ? new Pair(id, another) : new Pair(another, id);
        }
    }

    private record State(Instant at, boolean settled) {
    }

    private final Path file;
    private final Clock clock;
    private final Map<Pair, State> found = new LinkedHashMap<>();

    @Inject
    public FactContradictions(AgentConfig agent) {
        this(Path.of(agent.state().root(), FILE_NAME), Clock.systemUTC());
    }

    FactContradictions(Path file, Clock clock) {
        this.file = file;
        this.clock = clock;
        load();
    }

    synchronized boolean isKnown(String id, String another) {
        return found.containsKey(Pair.of(id, another));
    }

    public synchronized void add(String id, String another) {
        Pair pair = Pair.of(id, another);
        if (found.putIfAbsent(pair, new State(clock.instant(), false)) == null) {
            try {
                save();
            } catch (RuntimeException e) {
                found.remove(pair);
                throw e;
            }
        }
    }

    /**
     * Remembers that both facts are right.
     *
     * @return whether the pair was waiting for that
     */
    synchronized boolean settle(String id, String another) {
        Pair pair = Pair.of(id, another);
        State waiting = found.get(pair);
        if (waiting == null || waiting.settled()) {
            return false;
        }
        found.put(pair, new State(clock.instant(), true));
        try {
            save();
        } catch (RuntimeException e) {
            found.put(pair, waiting);
            throw e;
        }
        return true;
    }

    /** The pairs that wait for the owner, in the order they were found. */
    public synchronized List<Pair> open() {
        return found.entrySet().stream().filter(pair -> !pair.getValue().settled()).map(Map.Entry::getKey).toList();
    }

    /**
     * Forgets the pairs that lost one of their facts, because it was corrected, deleted or expired.
     *
     * @return how many pairs wait for the owner
     */
    public synchronized int prune(FactStore facts) {
        if (found.isEmpty()) {
            return 0;
        }
        Set<String> stored = facts.listAll().stream().map(FactView::id).collect(Collectors.toSet());
        if (found.keySet().removeIf(pair -> !stored.contains(pair.one()) || !stored.contains(pair.other()))) {
            save();
        }
        return open().size();
    }

    private void save() {
        ArrayNode pairs = JSON.createArrayNode();
        found.forEach((pair, state) -> pairs.addObject().put("one", pair.one()).put("other", pair.other())
                .put("at", state.at().toString()).put("settled", state.settled()));
        AtomicFiles.write(file,
                JSON.writerWithDefaultPrettyPrinter().writeValueAsString(JSON.createObjectNode().set("pairs", pairs)));
    }

    private void load() {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            for (JsonNode pair : JSON.readTree(Files.readString(file)).path("pairs")) {
                found.put(Pair.of(pair.path("one").stringValue(), pair.path("other").stringValue()),
                        new State(Instant.parse(pair.path("at").stringValue()), pair.path("settled").asBoolean(false)));
            }
        } catch (IOException | RuntimeException e) {
            Log.warnf("The contradicting facts at %s cannot be read (%s), so the review looks for them again", file,
                    e.getClass().getSimpleName());
            found.clear();
        }
    }
}
