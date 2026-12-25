package dev.omatheusmesmo.qlawkus.cognition.gate;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException;

import dev.langchain4j.data.message.ChatMessage;
import dev.omatheusmesmo.qlawkus.logging.FailureChain;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import io.quarkus.logging.Log;

/**
 * The single place the post-turn observers consult a {@link TurnGate}, and the owner of its policy.
 *
 * <p>
 * The policy is fail-open: when the gate throws, the turn counts as worth its generation, which is
 * exactly what happens without a gate. A gate exists to save work, so its failure must never silently
 * drop the work it was guarding. The failure is logged by its exception type and the safe provider detail,
 * never the message, since the message can carry part of the conversation, and it is counted as {@code error}.
 * While the decision model's breaker is open every turn fails the same way, so that is warned once, with its
 * action, and each further turn is only debug-logged until a gate call succeeds again.
 */
@ApplicationScoped
public class TurnGates {

    private static final int MAX_CAUSE_DEPTH = 5;

    private final TurnGate gate;
    private final AgentMeters meters;
    private final AtomicBoolean breakerReported = new AtomicBoolean();
    private volatile Boolean lastAnswerUnreadable;

    @Inject
    public TurnGates(TurnGate gate, AgentMeters meters) {
        this.gate = gate;
        this.meters = meters;
    }

    public boolean worthIt(TurnQuestion question, List<ChatMessage> messages) {
        try {
            boolean worthIt = WorkloadContext.callAs(WorkloadContext.BATCH, () -> gate.worthIt(question, messages));
            breakerReported.set(false);
            lastAnswerUnreadable = null;
            meters.turnGate(question.id(), worthIt ? AgentMeters.GATE_PASS : AgentMeters.GATE_SKIP);
            return worthIt;
        } catch (Exception e) {
            meters.turnGate(question.id(), AgentMeters.GATE_ERROR);
            report(question, e);
            return true;
        }
    }

    private void report(TurnQuestion question, Exception failure) {
        var unreadable = FailureChain.first(failure, DecisionAnswerException.class);
        if (!isBreakerOpen(failure)) {
            lastAnswerUnreadable = unreadable.isPresent();
            if (unreadable.isPresent()) {
                Log.warnf("Turn gate failed for %s: %s; the decision model answered in a form the gate cannot read, "
                        + "check its model under qlawkus.decision; running the generation anyway.", question.id(),
                        unreadable.get().getMessage());
            } else {
                Log.warnf(failure, "Turn gate failed for %s: %s; running the generation anyway. Check the decision model "
                        + "settings under qlawkus.decision if this repeats.", question.id(), Problems.describe(failure));
            }
        } else if (breakerReported.compareAndSet(false, true)) {
            if (unreadable.isPresent() || Boolean.TRUE.equals(lastAnswerUnreadable)) {
                Log.warnf("Turn gate circuit breaker is open (%s): the decision model answered in a form the gate "
                        + "cannot read; turns run without the gate until it recovers. Check its model under qlawkus.decision.",
                        Problems.describe(failure));
            } else if (Boolean.FALSE.equals(lastAnswerUnreadable)) {
                Log.warnf(failure,
                        "Turn gate circuit breaker is open (%s): the decision model is unreachable or misconfigured, "
                                + "so turns run without the gate until it recovers. Check the decision model settings under "
                                + "qlawkus.decision.",
                        Problems.describe(failure));
            } else {
                Log.warnf(failure, "Turn gate circuit breaker is open (%s): turns run without the gate until it "
                        + "recovers. Check the decision model settings under qlawkus.decision.",
                        Problems.describe(failure));
            }
        } else {
            Log.debugf("Turn gate skipped for %s while its circuit breaker is open", question.id());
        }
    }

    private static boolean isBreakerOpen(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof CircuitBreakerOpenException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
