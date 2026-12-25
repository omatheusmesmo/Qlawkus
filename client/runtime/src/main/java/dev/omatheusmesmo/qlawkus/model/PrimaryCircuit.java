package dev.omatheusmesmo.qlawkus.model;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import io.smallrye.faulttolerance.api.CircuitBreakerState;

/**
 * Whether the circuit of the primary chat model, on the owner's interactive workload, is open. It is a
 * read-only lookup by breaker name, the same one the readiness check uses, so polling it can never
 * promote a breaker's state.
 */
@ApplicationScoped
public class PrimaryCircuit {

    private final WorkloadGuards workloads;

    @Inject
    PrimaryCircuit(WorkloadGuards workloads) {
        this.workloads = workloads;
    }

    /** True while the primary is taken out of the path, so another tier answers. */
    public boolean isOpen() {
        String breaker = workloads.breakerName(WorkloadGuards.CHAT, WorkloadContext.INTERACTIVE);
        return CircuitBreakerMaintenance.get().currentState(breaker) == CircuitBreakerState.OPEN;
    }
}
