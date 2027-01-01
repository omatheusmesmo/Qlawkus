package dev.omatheusmesmo.qlawkus.triggers;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequirement;
import dev.omatheusmesmo.qlawkus.approval.UnattendedFloor;
import dev.omatheusmesmo.qlawkus.approval.UnattendedHolds;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;

/**
 * A trigger turn is unattended and starts from text a third party wrote. The owner's permission matrix still
 * decides, and on top of it a tool that deletes or sends always waits, as in a crew worker.
 */
@ApplicationScoped
public class TriggerApprovalRequirement implements ApprovalRequirement {

    private final UnattendedFloor floor;
    private final AgentDeliveryContext delivery;
    private final AgentMeters meters;

    @Inject
    public TriggerApprovalRequirement(UnattendedFloor floor, AgentDeliveryContext delivery, AgentMeters meters) {
        this.floor = floor;
        this.delivery = delivery;
        this.meters = meters;
    }

    @Override
    public boolean requires(String toolName) {
        String memoryId = delivery.memoryId();
        if (!ConversationId.isTrigger(memoryId) || !floor.mustWait(toolName)) {
            return false;
        }
        UnattendedHolds.record(meters, memoryId, AgentMeters.UNATTENDED_REASON_FLOOR);
        return true;
    }
}
