package dev.omatheusmesmo.qlawkus.specialists;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.ApprovedExecution;
import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;

/**
 * The rule for who may manage specialists and crews: an authenticated conversation of the owner. The unattended
 * heartbeat counts as one even when the owner has no chat to deliver to, so it gets the same standing a heartbeat with
 * a chat already has. So does a call the owner approved, which runs without the login of the turn that asked for it. The
 * unattended rules on each tool (templates only, approval holds) still apply on top.
 */
final class OwnerConversation {

    private OwnerConversation() {
    }

    static boolean isAuthenticated(AgentDeliveryContext delivery, AdminAuthConfig admin) {
        var origin = delivery.snapshot();
        return origin.memoryId() != null
                && (ApprovedExecution.active() || delivery.hasDeliveryInfo()
                        || admin.username().equals(origin.authenticatedOwner())
                        || (ConversationId.HEARTBEAT.equals(origin.memoryId()) && origin.unattended()));
    }
}
