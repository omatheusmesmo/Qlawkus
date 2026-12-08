package dev.omatheusmesmo.qlawkus.heartbeat;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequirement;
import dev.omatheusmesmo.qlawkus.approval.UnattendedFloor;
import dev.omatheusmesmo.qlawkus.approval.UnattendedHolds;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

/**
 * Decides what waits for the owner during a heartbeat turn, because nobody is watching it, according to
 * {@code qlawkus.heartbeat.unattended}. In {@code matrix} mode the owner's permission matrix decides as in
 * the owner's own chat and this adds only the unattended floor: a delete or a send always waits. In
 * {@code read-only} mode every tool that is not a read waits, and a tool the build did not classify counts
 * as the most restrictive class, so it waits too.
 */
@ApplicationScoped
public class HeartbeatApprovalRequirement implements ApprovalRequirement {

    private final ToolAccessRegistry access;
    private final UnattendedFloor floor;
    private final AgentDeliveryContext delivery;
    private final HeartbeatConfig config;
    private final AgentMeters meters;

    @Inject
    public HeartbeatApprovalRequirement(ToolAccessRegistry access, UnattendedFloor floor,
            AgentDeliveryContext delivery, HeartbeatConfig config, AgentMeters meters) {
        this.access = access;
        this.floor = floor;
        this.delivery = delivery;
        this.config = config;
        this.meters = meters;
    }

    /**
     * Counts a hold here, where it is decided and once per call, before the approval service can reuse a
     * pending request: a repeated ask for the same send is still a send the floor held.
     */
    @Override
    public boolean requires(String toolName) {
        String memoryId = delivery.memoryId();
        if (!ConversationId.HEARTBEAT.equals(memoryId)) {
            return false;
        }
        return switch (config.unattended()) {
            case MATRIX -> floor.mustWait(toolName) && hold(AgentMeters.UNATTENDED_REASON_FLOOR);
            case READ_ONLY -> access.classOf(toolName) != AccessClass.READ && hold(readOnlyReason(toolName));
        };
    }

    private String readOnlyReason(String toolName) {
        return access.find(toolName).isPresent()
                ? AgentMeters.UNATTENDED_REASON_READ_ONLY
                : AgentMeters.UNATTENDED_REASON_UNCLASSIFIED;
    }

    private boolean hold(String reason) {
        UnattendedHolds.record(meters, ConversationId.HEARTBEAT, reason);
        return true;
    }
}
