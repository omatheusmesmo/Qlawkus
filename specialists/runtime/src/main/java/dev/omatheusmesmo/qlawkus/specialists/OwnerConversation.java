package dev.omatheusmesmo.qlawkus.specialists;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;

/** The rule for who may manage specialists and crews: an authenticated conversation of the owner. */
final class OwnerConversation {

    private OwnerConversation() {
    }

    static boolean isAuthenticated(AgentDeliveryContext delivery, AdminAuthConfig admin) {
        var origin = delivery.snapshot();
        return origin.memoryId() != null
                && (delivery.hasDeliveryInfo() || admin.username().equals(origin.authenticatedOwner()));
    }
}
