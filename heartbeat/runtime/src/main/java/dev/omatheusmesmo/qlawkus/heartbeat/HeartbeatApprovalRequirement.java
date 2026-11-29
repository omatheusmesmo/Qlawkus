package dev.omatheusmesmo.qlawkus.heartbeat;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequirement;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Makes every tool that does more than read wait for the owner during a heartbeat turn, because nobody is
 * watching it. A tool the build did not classify counts as the most restrictive class, so it waits too.
 */
@ApplicationScoped
public class HeartbeatApprovalRequirement implements ApprovalRequirement {

    private final ToolAccessRegistry access;
    private final AgentDeliveryContext delivery;

    @Inject
    public HeartbeatApprovalRequirement(ToolAccessRegistry access, AgentDeliveryContext delivery) {
        this.access = access;
        this.delivery = delivery;
    }

    @Override
    public boolean requires(String toolName) {
        return ConversationId.HEARTBEAT.equals(delivery.memoryId()) && access.classOf(toolName) != AccessClass.READ;
    }
}
