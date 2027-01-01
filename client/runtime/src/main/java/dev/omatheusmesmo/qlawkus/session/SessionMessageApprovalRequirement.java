package dev.omatheusmesmo.qlawkus.session;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequirement;
import dev.omatheusmesmo.qlawkus.approval.UnattendedHolds;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;

/**
 * A session writes to another one freely only while it works on what the owner wrote there. After it read a message of
 * another session, or in a turn nobody watches, the owner decides, so sessions cannot keep each other busy.
 */
@ApplicationScoped
public class SessionMessageApprovalRequirement implements ApprovalRequirement {

    private final AgentDeliveryContext delivery;
    private final SessionMailbox mailbox;
    private final AgentMeters meters;

    @Inject
    public SessionMessageApprovalRequirement(AgentDeliveryContext delivery, SessionMailbox mailbox, AgentMeters meters) {
        this.delivery = delivery;
        this.mailbox = mailbox;
        this.meters = meters;
    }

    @Override
    public boolean requires(String toolName) {
        String conversation = delivery.memoryId();
        if (!SessionMessageTool.SEND.equals(toolName) || ConversationId.isUnattended(conversation)
                || !delivery.unattended() && mailbox.hopsOf(conversation) == 0
                || mailbox.hasAnyReplyExemption(conversation)) {
            return false;
        }
        UnattendedHolds.record(meters, conversation, AgentMeters.UNATTENDED_REASON_FLOOR);
        return true;
    }
}
