package dev.omatheusmesmo.qlawkus.health;

import java.time.Instant;

import jakarta.inject.Inject;

import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.HealthCheckResponseBuilder;
import org.eclipse.microprofile.health.Readiness;

import dev.omatheusmesmo.qlawkus.model.ModelFallbackConfig;
import dev.omatheusmesmo.qlawkus.model.PermanentFailures;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.model.WorkloadGuards;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import io.smallrye.faulttolerance.api.CircuitBreakerState;

/**
 * Reports whether the agent still has a model it can reach, read from the two circuit breakers the
 * fallback chain maintains - one for chat (shared by the sync and streaming transports, since both
 * hit the same completions endpoint), one for embeddings. Nothing here calls a model: a readiness
 * probe runs every few seconds, and an inference just to answer it would bill the owner for being
 * monitored.
 *
 * <p>
 * An open chat circuit alone is not unreadiness. The primary failing while the secondary or the
 * Ollama fallback serves is degraded, not unable - taking the pod out of rotation there would turn a
 * provider incident into an outage. The check goes down only when the chat circuit is open <em>and</em>
 * no fallback is configured, which is the state where a turn has nowhere left to go.
 *
 * <p>
 * The embedding surface is reported as data and never decides the status: a turn whose memory lookup
 * fails goes on without recalled facts, so the agent still answers.
 *
 * <p>
 * A breaker never sees a rejected key: retrying it cannot help and the secondary uses the same key, so
 * the guards skip both and the breaker stays CLOSED while every turn fails. That case is read from
 * {@link PermanentFailures} instead: a run of consecutive permanent failures on the chat surface reports
 * DOWN, naming the status, unless the next tier answered in place of the primary, which it can when the
 * provider does not serve the primary's model.
 *
 * <p>
 * Because a breaker only opens after real failures, this reports UP on a fresh pod that has never
 * called anything. Startup reachability is a different question and is deliberately not answered
 * here.
 *
 * <p>
 * State is read through {@code CircuitBreakerMaintenance.currentState(name)}, a read-only lookup:
 * nothing here can promote a state as a side effect of being polled.
 */
@Readiness
public class ModelReadinessCheck implements HealthCheck {

    static final String NAME = "qlawkus-model";

    private final ModelFallbackConfig config;
    private final WorkloadGuards workloads;
    private final PermanentFailures failures;

    @Inject
    public ModelReadinessCheck(ModelFallbackConfig config, WorkloadGuards workloads, PermanentFailures failures) {
        this.config = config;
        this.workloads = workloads;
        this.failures = failures;
    }

    /**
     * Readiness answers whether this instance can serve, so only the interactive workload decides the
     * status. A background breaker that opened is reported as data and nothing more: letting it turn
     * the pod unready would rebuild, in the health layer, exactly the coupling the workloads were
     * introduced to remove - a nightly job taking the instance out of rotation.
     */
    @Override
    public HealthCheckResponse call() {
        CircuitBreakerState chat = stateOf(WorkloadGuards.CHAT, WorkloadContext.INTERACTIVE);
        CircuitBreakerState embedding = stateOf(WorkloadGuards.EMBEDDING, WorkloadContext.INTERACTIVE);
        boolean fallbackEnabled = config.fallbackEnabled();
        boolean circuitBlocked = chat == CircuitBreakerState.OPEN && !fallbackEnabled;

        HealthCheckResponseBuilder response = HealthCheckResponse.named(NAME)
                .withData("chatCircuit", chat.name())
                .withData("embeddingCircuit", embedding.name())
                .withData("secondaryCircuit", stateOf(WorkloadGuards.CHAT_SECONDARY, WorkloadContext.INTERACTIVE).name())
                .withData("fallbackEnabled", fallbackEnabled);
        Instant now = Instant.now();
        boolean chatBlocked = reportPermanent(response, WorkloadGuards.CHAT, now);
        reportPermanent(response, WorkloadGuards.EMBEDDING, now);
        response.status(!(circuitBlocked || chatBlocked));

        for (String workload : workloads.names()) {
            if (WorkloadContext.INTERACTIVE.equals(workload)) {
                continue;
            }
            response.withData(workload + "ChatCircuit", stateOf(WorkloadGuards.CHAT, workload).name());
            response.withData(workload + "EmbeddingCircuit",
                    stateOf(WorkloadGuards.EMBEDDING, workload).name());
            response.withData(workload + "SecondaryCircuit",
                    stateOf(WorkloadGuards.CHAT_SECONDARY, workload).name());
            response.withData(workload + "ChatPermanentFailures",
                    failures.streak(WorkloadGuards.CHAT, workload).consecutive());
            response.withData(workload + "EmbeddingPermanentFailures",
                    failures.streak(WorkloadGuards.EMBEDDING, workload).consecutive());
        }
        return response.build();
    }

    /**
     * Reports the interactive streak for one surface and returns whether it blocks serving. The error
     * names the status, also while another tier covers for it, because the fix differs by it: a 410 means the model was
     * retired, a 401 or
     * 403 a credential, a 404 a model name.
     */
    private boolean reportPermanent(HealthCheckResponseBuilder response, String surface, Instant now) {
        PermanentFailures.Streak streak = failures.streak(surface, WorkloadContext.INTERACTIVE);
        response.withData(surface + "PermanentFailures", streak.consecutive());
        ModelFallbackConfig.PermanentFailure policy = config.permanentFailure();
        if (!streak.blocks(policy.threshold(), policy.window(), now)) {
            return false;
        }
        response.withData(surface + "Error", "primary " + surface + " model answered HTTP " + streak.status()
                + " on " + streak.consecutive() + " consecutive calls");
        return !streak.covered();
    }

    private CircuitBreakerState stateOf(String surface, String workload) {
        return CircuitBreakerMaintenance.get().currentState(workloads.breakerName(surface, workload));
    }
}
