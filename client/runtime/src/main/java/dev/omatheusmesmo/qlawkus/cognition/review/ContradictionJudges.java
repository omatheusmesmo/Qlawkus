package dev.omatheusmesmo.qlawkus.cognition.review;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.cognition.MemoryAdminService;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.quarkus.logging.Log;

/**
 * Looks at two facts the review keeps, and remembers the pair when they contradict each other. It never deletes: only the
 * owner knows which of the two holds, and a page the agent read could otherwise replace what the owner said.
 *
 * <p>
 * A pair is asked about once, and never when one of the two is the journal of a day or a message: those say what was true
 * when they were written. Each answer is counted on the turn-gate meter under the question {@code contradicting-fact}:
 * {@code pass} is a contradiction, {@code skip} a pair that goes together, {@code error} a judge that failed.
 */
@ApplicationScoped
public class ContradictionJudges {

    static final String QUESTION = "contradicting-fact";

    private final ContradictionJudge judge;
    private final FactContradictions found;
    private final FactStore facts;
    private final AgentMeters meters;

    @Inject
    public ContradictionJudges(ContradictionJudge judge, FactContradictions found, FactStore facts, AgentMeters meters) {
        this.judge = judge;
        this.found = found;
        this.facts = facts;
        this.meters = meters;
    }

    /** Never throws, so a review goes on to its next pair. */
    public void look(String fact, String other) {
        try {
            String id = FactChunker.factId(fact);
            String otherId = FactChunker.factId(other);
            if (found.isKnown(id, otherId) || !canBeCorrected(id) || !canBeCorrected(otherId)) {
                return;
            }
            boolean contradicts = WorkloadContext.callAs(WorkloadContext.BATCH, () -> judge.contradicts(fact, other));
            if (contradicts) {
                found.add(id, otherId);
            }
            meters.turnGate(QUESTION, contradicts ? AgentMeters.GATE_PASS : AgentMeters.GATE_SKIP);
        } catch (Exception e) {
            Log.warnf("Contradiction judge failed (%s); the pair is looked at again on a later pass",
                    e.getClass().getSimpleName());
            meters.turnGate(QUESTION, AgentMeters.GATE_ERROR);
        }
    }

    private boolean canBeCorrected(String id) {
        Optional<FactView> stored = facts.get(id);
        return stored.isPresent() && !MemoryAdminService.isRecord(stored.get());
    }
}
