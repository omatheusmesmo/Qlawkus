package dev.omatheusmesmo.qlawkus.cognition;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.quarkus.logging.Log;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduled.ConcurrentExecution;

/**
 * Gives the facts saved while the embedding model was down their embeddings once it is back, with no restart. With
 * nothing missing a run costs a look at memory ({@link FactStore#indexMissing}).
 */
@ApplicationScoped
public class FactIndexJob {

    private final FactStore facts;

    @Inject
    public FactIndexJob(FactStore facts) {
        this.facts = facts;
    }

    @Scheduled(identity = "fact-index", concurrentExecution = ConcurrentExecution.SKIP, every = "10m", delayed = "10m")
    public void run() {
        try {
            long indexed = WorkloadContext.callAs(WorkloadContext.BATCH, facts::indexMissing);
            if (indexed > 0) {
                Log.infof("The embedding model is back: %d stored entries can be searched by meaning again", indexed);
            }
        } catch (RuntimeException failure) {
            Log.debugf("Stored facts still wait for their embeddings (%s)", Problems.describe(failure));
        }
    }
}
