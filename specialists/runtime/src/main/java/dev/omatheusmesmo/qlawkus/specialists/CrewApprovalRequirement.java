package dev.omatheusmesmo.qlawkus.specialists;

import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequirement;
import dev.omatheusmesmo.qlawkus.approval.UnattendedFloor;
import dev.omatheusmesmo.qlawkus.approval.UnattendedHolds;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;

/**
 * Inside a crew worker the owner's permission matrix decides, as in the owner's own turn, with one floor
 * added because nobody watches: a delete or a send always waits. {@code cancelCrew} is left out, since inside a worker it
 * refuses on the spot and asking the owner to approve it would only produce a request that cannot be honored.
 */
@ApplicationScoped
public class CrewApprovalRequirement implements ApprovalRequirement {

    private static final Set<String> REFUSED_BY_THE_TOOL = Set.of("cancelCrew", "noteToCrew", "cancelWorker",
            "retryWorker");

    private final UnattendedFloor floor;
    private final AgentDeliveryContext delivery;
    private final AgentMeters meters;

    @Inject
    public CrewApprovalRequirement(UnattendedFloor floor, AgentDeliveryContext delivery, AgentMeters meters) {
        this.floor = floor;
        this.delivery = delivery;
        this.meters = meters;
    }

    @Override
    public boolean requires(String toolName) {
        String memoryId = delivery.memoryId();
        if (!ConversationId.isCrew(memoryId) || REFUSED_BY_THE_TOOL.contains(toolName) || !floor.mustWait(toolName)) {
            return false;
        }
        UnattendedHolds.record(meters, memoryId, AgentMeters.UNATTENDED_REASON_FLOOR);
        return true;
    }
}
