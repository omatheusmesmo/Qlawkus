package dev.omatheusmesmo.qlawkus.cognition;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.interceptor.Interceptor;

import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.ops.StartupWork;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduled.ConcurrentExecution;

/**
 * Gives the facts with no embedding theirs: right after the start, for what the index on disk does not hold, and every
 * few minutes, for the ones saved while the embedding model was down. With nothing missing a run costs a look at memory
 * ({@link FactStore#indexMissing}).
 */
@ApplicationScoped
public class FactIndexJob {

    private final FactStore facts;

    @Inject
    public FactIndexJob(FactStore facts) {
        this.facts = facts;
    }

    /** Starts after the work of the startup report, which waits for all that started before it and not for this. */
    public void onStart(@Observes @Priority(Interceptor.Priority.LIBRARY_AFTER + 2000) StartupEvent event,
            StartupWork work) {
        work.start("fact-index", this::run);
    }

    @Scheduled(identity = "fact-index", concurrentExecution = ConcurrentExecution.SKIP, every = "10m", delayed = "10m")
    public void run() {
        try {
            long indexed = WorkloadContext.callAs(WorkloadContext.BATCH, facts::indexMissing);
            if (indexed > 0) {
                Log.infof("%d stored entries got their embeddings and can be searched by meaning", indexed);
            }
        } catch (RuntimeException failure) {
            Log.debugf("Stored facts still wait for their embeddings (%s)", Problems.describe(failure));
        }
    }
}
