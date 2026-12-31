package dev.omatheusmesmo.qlawkus.cognition;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.segment.TextSegment;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.quarkus.logging.Log;

/**
 * What the agent remembers of the facts that a lookup by vector does not find. While the lookup fails, which is every
 * lookup when the embedding model is down, those are all of them, chosen by their words and age ({@link FactsByWords}).
 * The lookup keeps its own failure when the facts cannot be read either, or when the owner turned this off. While it
 * works, they are the ones that wait for their vector, chosen by their words alone.
 */
@ApplicationScoped
public class OutageRecall {

    /** The newest facts looked at, so a turn during an outage costs the same however large the memory is. */
    static final int READ = 1000;

    /** The most that is added to a lookup that worked, which has already found what is closest to the question. */
    static final int ADDED = 3;

    private final FactStore facts;
    private final AgentConfig config;

    @Inject
    public OutageRecall(FactStore facts, AgentConfig config) {
        this.facts = facts;
        this.config = config;
    }

    List<TextSegment> recall(String question, RuntimeException failure) {
        int limit = config.activeMemory().outageResults();
        if (limit <= 0) {
            throw failure;
        }
        List<TextSegment> newestFirst;
        try {
            Instant now = Instant.now();
            newestFirst = facts.newestFacts(READ).stream().filter(fact -> !FactExpiry.expired(fact, now)).toList();
        } catch (RuntimeException unreadable) {
            failure.addSuppressed(unreadable);
            throw failure;
        }
        Log.warnf("Memory lookup failed (%s), facts are chosen by their words and age", Problems.describe(failure));
        return FactsByWords.choose(question, newestFirst, limit);
    }

    /** The facts to add to what a lookup {@code found}. None when they cannot be read, so the lookup never loses its own. */
    List<TextSegment> waiting(String question, List<TextSegment> found) {
        int limit = Math.min(ADDED, config.activeMemory().outageResults());
        if (limit <= 0) {
            return List.of();
        }
        try {
            Set<String> known = found.stream().flatMap(fact -> FactChunker.factIdOf(fact).stream()).collect(Collectors.toSet());
            Instant now = Instant.now();
            List<TextSegment> waiting = facts.waitingFacts(READ).stream()
                    .filter(fact -> !FactExpiry.expired(fact, now) && !known.contains(FactChunker.factId(fact.text())))
                    .toList();
            return waiting.isEmpty() ? List.of()
                    : FactsByWords.telling(question, waiting, facts.newestFacts(READ), limit);
        } catch (RuntimeException unreadable) {
            Log.warnf("Facts that wait for their embedding are left out (%s)", Problems.describe(unreadable));
            return List.of();
        }
    }
}
