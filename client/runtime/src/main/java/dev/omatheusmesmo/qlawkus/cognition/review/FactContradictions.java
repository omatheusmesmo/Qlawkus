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
 * ids and never the text. A fact that is corrected gets another id, so its pairs are over by themselves. A file that
 * cannot be read counts as empty: the review then finds the pairs again.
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

    private final Path file;
    private final Clock clock;
    private final Map<Pair, Instant> found = new LinkedHashMap<>();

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

    synchronized void add(String id, String another) {
        Pair pair = Pair.of(id, another);
        if (found.putIfAbsent(pair, clock.instant()) == null) {
            try {
                save();
            } catch (RuntimeException e) {
                found.remove(pair);
                throw e;
            }
        }
    }

    public synchronized List<Pair> pairs() {
        return List.copyOf(found.keySet());
    }

    /**
     * Forgets the pairs that lost one of their facts, because it was corrected, deleted or expired.
     *
     * @return how many pairs are left
     */
    public synchronized int prune(FactStore facts) {
        if (found.isEmpty()) {
            return 0;
        }
        Set<String> stored = facts.listAll().stream().map(FactView::id).collect(Collectors.toSet());
        if (found.keySet().removeIf(pair -> !stored.contains(pair.one()) || !stored.contains(pair.other()))) {
            save();
        }
        return found.size();
    }

    private void save() {
        ArrayNode pairs = JSON.createArrayNode();
        found.forEach((pair, at) -> pairs.addObject().put("one", pair.one()).put("other", pair.other()).put("at",
                at.toString()));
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
                        Instant.parse(pair.path("at").stringValue()));
            }
        } catch (IOException | RuntimeException e) {
            Log.warnf("The contradicting facts at %s cannot be read (%s), so the review looks for them again", file,
                    e.getClass().getSimpleName());
            found.clear();
        }
    }
}
