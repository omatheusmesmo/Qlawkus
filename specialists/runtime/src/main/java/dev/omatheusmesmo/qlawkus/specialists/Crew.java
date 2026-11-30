package dev.omatheusmesmo.qlawkus.specialists;

import io.quarkus.runtime.annotations.RegisterForReflection;
import java.time.Instant;
import java.util.List;
import java.util.function.UnaryOperator;

/** One crew on the board, started by {@code principal}. {@code notified} records that its completion notice was already decided. */
@RegisterForReflection
public record Crew(String id, String title, String principal, Instant createdAt, CrewOrigin origin,
        boolean notified, List<CrewWorker> workers) {

    public Crew {
        workers = List.copyOf(workers);
    }

    boolean settled() {
        return workers.stream().allMatch(worker -> worker.state().isFinished());
    }

    Crew update(UnaryOperator<CrewWorker> change) {
        return new Crew(id, title, principal, createdAt, origin, notified, workers.stream().map(change).toList());
    }

    Crew update(String name, UnaryOperator<CrewWorker> change) {
        return update(worker -> worker.name().equals(name) ? change.apply(worker) : worker);
    }

    Crew markNotified() {
        return new Crew(id, title, principal, createdAt, origin, true, workers);
    }
}
