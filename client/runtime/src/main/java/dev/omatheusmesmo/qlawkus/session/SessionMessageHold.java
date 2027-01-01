package dev.omatheusmesmo.qlawkus.session;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.ApprovalBinding;
import dev.omatheusmesmo.qlawkus.approval.UnattendedHolds;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import tools.jackson.databind.JsonNode;

/**
 * Holds a {@code sendToSession} call when its pair has no owner grant yet, or when the loop hold applies
 * without a matching one-time reply expectation. A pair grant never lifts the loop hold.
 */
@ApplicationScoped
public class SessionMessageHold {

    private final SessionMailbox mailbox;
    private final PermissionService permissions;
    private final AgentDeliveryContext delivery;
    private final AgentMeters meters;

    @Inject
    public SessionMessageHold(SessionMailbox mailbox, PermissionService permissions, AgentDeliveryContext delivery,
            AgentMeters meters) {
        this.mailbox = mailbox;
        this.permissions = permissions;
        this.delivery = delivery;
        this.meters = meters;
    }

    public boolean holds(String toolName, String arguments, Object memoryId) {
        if (!SessionMessageTool.SEND.equals(toolName) || memoryId == null) {
            return false;
        }
        String from = memoryId.toString();
        if (ConversationId.isUnattended(from)) {
            return false;
        }
        JsonNode args = ApprovalBinding.parse(arguments);
        String target = args.path("session").asString("");
        boolean expectReply = args.path("expectReply").asBoolean(false);
        Optional<Session> resolved = mailbox.resolve(from, target);
        boolean replyExempt = resolved.isPresent() && mailbox.expectsReply(resolved.get().id(), from);
        if (replyExempt && expectReply) {
            return true;
        }
        boolean loopApplies = delivery.unattended() || mailbox.hopsOf(from) > 0;
        if (loopApplies && !replyExempt) {
            if (!UnattendedHolds.hasCurrent()) {
                UnattendedHolds.record(meters, from, AgentMeters.UNATTENDED_REASON_FLOOR);
            }
            return true;
        }
        if (resolved.isPresent() && !permissions.allowsSessionPair(from, resolved.get().id())) {
            UnattendedHolds.recordSessionPair();
            return true;
        }
        return false;
    }
}
