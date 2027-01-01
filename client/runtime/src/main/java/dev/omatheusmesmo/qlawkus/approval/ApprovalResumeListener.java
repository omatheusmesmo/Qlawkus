package dev.omatheusmesmo.qlawkus.approval;

import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.infrastructure.Infrastructure;

/**
 * Resumes the conversation a decided request came from, so the agent can tell the owner what happened
 * or carry on. It runs for owner decisions only: an expiry or a boot-time review is reported to the chat
 * without a model turn, so nothing spends tokens while the owner is away.
 *
 * <p>
 * The turn runs on the interactive workload, since the owner is waiting for it, and its reply goes to
 * the chat the request came from through the same event as every other agent reply.
 */
@ApplicationScoped
public class ApprovalResumeListener {

    private final AgentRunner agentRunner;

    private final AgentDeliveryContext deliveryContext;
    private final Event<WorkflowResultReadyEvent> resultEvent;
    private final Instance<CrewOutcomeSink> crewOutcomes;
    private final ApprovalService approvals;
    private final ConversationTurnGate gate;

    @Inject
    public ApprovalResumeListener(AgentRunner agentRunner, AgentDeliveryContext deliveryContext,
            Event<WorkflowResultReadyEvent> resultEvent, Instance<CrewOutcomeSink> crewOutcomes, ApprovalService approvals,
            ConversationTurnGate gate) {
        this.agentRunner = agentRunner;
        this.deliveryContext = deliveryContext;
        this.resultEvent = resultEvent;
        this.crewOutcomes = crewOutcomes;
        this.approvals = approvals;
        this.gate = gate;
    }

    void onOutcome(@ObservesAsync ApprovalOutcomeEvent event) {
        Infrastructure.getDefaultWorkerPool().execute(() -> withRequestContext(() -> resume(event)));
    }

    void resume(ApprovalRequest request) {
        resume(new ApprovalOutcomeEvent(request));
    }

    void resume(ApprovalOutcomeEvent event) {
        ApprovalRequest request = event.request();
        if (ConversationId.isCrew(request.memoryId())) {
            reportCrewOutcome(request);
            return;
        }
        if (request.providerId() == null || request.chatId() == null) {
            Log.infof("Approval request %s decided with no origin chat; the agent is not resumed", request.id());
            return;
        }
        AgentDeliveryContext.Snapshot previous = deliveryContext.snapshot();
        deliveryContext.set(request.memoryId(), request.providerId(), request.chatId(), request.threadId(), false);
        try {
            List<ApprovalRequest> siblings = approvals.list().stream()
                    .filter(other -> !other.id().equals(request.id())
                            && Objects.equals(request.memoryId(), other.memoryId()))
                    .toList();
            if (event.batch().isEmpty() && siblings.stream().anyMatch(ApprovalResumeListener::stillRunning)) {
                Log.infof("Approval request %s decided while others of its conversation still run; the last one "
                        + "to finish resumes the agent", request.id());
                return;
            }
            List<ApprovalRequest> related = Stream.concat(event.batch().stream().skip(1), siblings.stream())
                    .distinct().limit(ApprovalResumePrompt.RELATED_MAX).toList();
            String prompt = ApprovalResumePrompt.render(request, related);
            String response = gate.exclusively(request.memoryId(), () -> agentRunner.chat(request.memoryId(), prompt));
            if (response != null && !response.isBlank()) {
                resultEvent.fireAsync(new WorkflowResultReadyEvent(MessageOrigin.REPLY, request.providerId(), request.chatId(),
                        request.threadId(),
                        response));
            }
            Log.infof("Approval request %s resumed the agent, responseLen=%d", request.id(),
                    response == null ? 0 : response.length());
        } catch (RuntimeException e) {
            Log.errorf(e, "Approval request %s could not resume the agent", request.id());
        } finally {
            deliveryContext.restore(previous);
        }
    }

    private static boolean stillRunning(ApprovalRequest other) {
        return other.status() == ApprovalStatus.APPROVED || other.status() == ApprovalStatus.EXECUTING;
    }

    private void reportCrewOutcome(ApprovalRequest request) {
        if (crewOutcomes != null) {
            for (CrewOutcomeSink sink : crewOutcomes) {
                try {
                    sink.decided(request);
                } catch (RuntimeException failure) {
                    Log.warnf("Crew board did not take approval request %s (%s)", request.id(),
                            failure.getClass().getSimpleName());
                }
            }
        }
        if (request.providerId() != null && request.chatId() != null) {
            resultEvent.fireAsync(new WorkflowResultReadyEvent(MessageOrigin.REPLY, request.providerId(), request.chatId(),
                    request.threadId(),
                    crewOutcome(request)));
        }
    }

    /** A crew worker's conversation is gone once it ends, so the decision is reported without a turn. */
    private static String crewOutcome(ApprovalRequest request) {
        String outcome = "Approval request " + request.id() + " from a crew worker, tool " + request.toolName()
                + ": " + request.status().name() + ".";
        return request.resultSummary() == null ? outcome : outcome + " " + request.resultSummary();
    }

    private static void withRequestContext(Runnable work) {
        ManagedContext requestContext = Arc.container().requestContext();
        boolean activated = false;
        if (!requestContext.isActive()) {
            requestContext.activate();
            activated = true;
        }
        try {
            work.run();
        } finally {
            if (activated) {
                requestContext.terminate();
            }
        }
    }
}
