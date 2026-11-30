package dev.omatheusmesmo.qlawkus.heartbeat;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequirement;
import dev.omatheusmesmo.qlawkus.approval.UnattendedFloor;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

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

    @Inject
    public HeartbeatApprovalRequirement(ToolAccessRegistry access, UnattendedFloor floor,
            AgentDeliveryContext delivery, HeartbeatConfig config) {
        this.access = access;
        this.floor = floor;
        this.delivery = delivery;
        this.config = config;
    }

    @Override
    public boolean requires(String toolName) {
        if (!ConversationId.HEARTBEAT.equals(delivery.memoryId())) {
            return false;
        }
        return switch (config.unattended()) {
            case MATRIX -> floor.mustWait(toolName);
            case READ_ONLY -> access.classOf(toolName) != AccessClass.READ;
        };
    }
}
