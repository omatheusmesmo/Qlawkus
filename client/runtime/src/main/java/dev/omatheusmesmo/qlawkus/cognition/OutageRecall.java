package dev.omatheusmesmo.qlawkus.cognition;

import java.time.Instant;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.segment.TextSegment;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.quarkus.logging.Log;

/**
 * What the agent remembers while a lookup by vector fails, which is every lookup when the embedding model is down:
 * facts chosen by their words and age ({@link FactsByWords}). The lookup keeps its own failure when the facts cannot be
 * read either, or when the owner turned this off.
 */
@ApplicationScoped
public class OutageRecall {

    /** The newest facts looked at, so a turn during an outage costs the same however large the memory is. */
    static final int READ = 1000;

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
}
