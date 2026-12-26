package dev.omatheusmesmo.qlawkus.ops;

import static dev.omatheusmesmo.qlawkus.ops.DiagnosticLine.Severity.DEGRADED;
import static dev.omatheusmesmo.qlawkus.ops.DiagnosticLine.Severity.OK;

import java.util.List;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.store.FactStore;

/**
 * Reports stored facts that lack an embedding vector, both to {@link DiagnosticsContributor}
 * ({@code memory}) and as the {@code qlawkus.memory.facts.unindexed} Micrometer gauge.
 */
@ApplicationScoped
public class MemoryDiagnostics implements DiagnosticsContributor {

    private static final String ACTION = "Check the embedding model: missing vectors are tried again every 10 minutes, or at once with POST /api/admin/cognition/reconcile.";

    private final FactStore factStore;
    private final AgentMeters meters;

    @Inject
    public MemoryDiagnostics(FactStore factStore, AgentMeters meters) {
        this.factStore = factStore;
        this.meters = meters;
    }

    @PostConstruct
    void registerGauge() {
        meters.memoryFactsUnindexed(this, MemoryDiagnostics::unindexedCount);
    }

    @Override
    public List<DiagnosticLine> lines() {
        FactStore.IndexStatus status = status();
        if (status.indexing()) {
            return List.of(new DiagnosticLine("memory",
                    "facts=%d indexed=%d indexing=%d".formatted(status.total(), status.indexed(), status.unindexed()),
                    OK, null));
        }
        if (status.unindexed() == 0) {
            return List.of(new DiagnosticLine("memory",
                    "facts=%d indexed=%d".formatted(status.total(), status.indexed()), OK, null));
        }
        StringBuilder summary = new StringBuilder();
        summary.append("facts=").append(status.total())
                .append(" indexed=").append(status.indexed())
                .append(" unindexed=").append(status.unindexed());
        if (status.refused() > 0) {
            summary.append(" refused=").append(status.refused());
        }
        if (status.lastFailure() != null && !status.lastFailure().isBlank()) {
            summary.append(" (").append(status.lastFailure()).append(')');
        }
        return List.of(new DiagnosticLine("memory", summary.toString(), DEGRADED, ACTION));
    }

    private double unindexedCount() {
        try {
            return status().unindexed();
        } catch (RuntimeException e) {
            return Double.NaN;
        }
    }

    private FactStore.IndexStatus status() {
        FactStore.IndexStatus status = factStore.indexStatus();
        return status == null ? FactStore.IndexStatus.EMPTY : status;
    }
}
