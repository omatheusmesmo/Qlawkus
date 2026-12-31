package dev.omatheusmesmo.qlawkus.cognition.review;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.cognition.MemoryAdminService;
import dev.omatheusmesmo.qlawkus.cognition.review.FactContradictions.Pair;
import dev.omatheusmesmo.qlawkus.dto.Contradiction;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;

/**
 * What the owner decides about two facts that contradict each other: which one is kept, or that both are right. One
 * decision is taken at a time and only on a pair that still waits, so two windows that keep one fact each never cost both.
 */
@ApplicationScoped
public class ContradictionDecisions {

    private static final Comparator<FactView> OWNER_THEN_NEWER = Comparator
            .comparing((FactView fact) -> !FactOrigin.OWNER.value().equals(fact.origin()))
            .thenComparing(FactView::savedAt, Comparator.nullsLast(Comparator.reverseOrder()));

    private final FactContradictions found;
    private final MemoryAdminService memory;
    private final Clock clock;

    @Inject
    public ContradictionDecisions(FactContradictions found, MemoryAdminService memory) {
        this(found, memory, Clock.systemUTC());
    }

    ContradictionDecisions(FactContradictions found, MemoryAdminService memory, Clock clock) {
        this.found = found;
        this.memory = memory;
        this.clock = clock;
    }

    /** The pairs that wait, without the ones that lost a fact since the last review. */
    public List<Contradiction> open(int limit) {
        return found.open().stream().flatMap(pair -> stored(pair).stream()).limit(limit).toList();
    }

    /**
     * Keeps the first fact and forgets the other one.
     *
     * @return false when the two do not wait for a decision, and then nothing is forgotten
     */
    public synchronized boolean keep(String id, String other) {
        return waits(id, other) && memory.deleteFact(other);
    }

    /**
     * Keeps both facts, which are not reported together again.
     *
     * @return false when the two do not wait for a decision
     */
    public synchronized boolean keepBoth(String id, String other) {
        return waits(id, other) && found.settle(id, other);
    }

    private boolean waits(String id, String other) {
        Pair pair = Pair.of(id, other);
        return found.open().contains(pair) && stored(pair).isPresent();
    }

    private Optional<Contradiction> stored(Pair pair) {
        Instant now = clock.instant();
        List<FactView> facts = Stream.of(pair.one(), pair.other()).flatMap(id -> memory.fact(id).stream())
                .filter(fact -> fact.validUntil() == null || fact.validUntil().isAfter(now))
                .sorted(OWNER_THEN_NEWER).toList();
        return facts.size() < 2 ? Optional.empty() : Optional.of(new Contradiction(facts.getFirst(), facts.getLast()));
    }
}
