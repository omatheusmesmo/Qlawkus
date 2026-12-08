package dev.omatheusmesmo.qlawkus.specialists;

import java.time.Instant;
import java.util.List;
import java.util.function.UnaryOperator;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * One crew on the board, started by {@code principal}. {@code notified} records that its completion notice
 * was already decided. {@code tokens} is what its workers' model responses reported in all, and {@code stopReason}
 * is set once the crew was stopped on purpose. {@code request} is what the owner asked in the turn that started it,
 * redacted and bounded, and {@code summary} is the answer the closing turn wrote from the results; both are
 * {@code null} until there is one.
 */
@RegisterForReflection
public record Crew(String id, String title, String principal, Instant createdAt, CrewOrigin origin,
        boolean notified, List<CrewWorker> workers, long tokens, StopReason stopReason, String request,
        String summary) {

    /** Why a crew was stopped before its workers finished. */
    @RegisterForReflection
    public enum StopReason {
        BUDGET
    }

    public Crew {
        workers = List.copyOf(workers);
    }

    boolean settled() {
        return workers.stream().allMatch(worker -> worker.state().isFinished());
    }

    Crew update(UnaryOperator<CrewWorker> change) {
        return new Crew(id, title, principal, createdAt, origin, notified, workers.stream().map(change).toList(),
                tokens, stopReason, request, summary);
    }

    Crew update(String name, UnaryOperator<CrewWorker> change) {
        return update(worker -> worker.name().equals(name) ? change.apply(worker) : worker);
    }

    Crew markNotified() {
        return new Crew(id, title, principal, createdAt, origin, true, workers, tokens, stopReason, request, summary);
    }

    Crew withTokens(long total) {
        return new Crew(id, title, principal, createdAt, origin, notified, workers, total, stopReason, request,
                summary);
    }

    Crew stoppedFor(StopReason reason) {
        return new Crew(id, title, principal, createdAt, origin, notified, workers, tokens, reason, request, summary);
    }

    Crew withSummary(String text) {
        return new Crew(id, title, principal, createdAt, origin, notified, workers, tokens, stopReason, request, text);
    }
}
