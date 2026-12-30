package dev.omatheusmesmo.qlawkus.tools.google.auth;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import io.quarkus.logging.Log;

@ApplicationScoped
public class GoogleAuthDeliveryContext {

    private final Instance<AgentDeliveryContext> agentDeliveryContext;

    @Inject
    public GoogleAuthDeliveryContext(Instance<AgentDeliveryContext> agentDeliveryContext) {
        this.agentDeliveryContext = agentDeliveryContext;
    }

    public String memoryId() {
        if (agentDeliveryContext.isUnsatisfied()) {
            return null;
        }
        return agentDeliveryContext.get().memoryId();
    }

    public String providerId() {
        if (agentDeliveryContext.isUnsatisfied()) {
            return null;
        }
        return agentDeliveryContext.get().providerId();
    }

    public String chatId() {
        if (agentDeliveryContext.isUnsatisfied()) {
            return null;
        }
        return agentDeliveryContext.get().chatId();
    }

    /** Whether nobody reads this turn as it runs, so a link that lasts ten minutes would be dead when the owner sees it. */
    public boolean unattended() {
        return ConversationId.isUnattended(memoryId())
                || agentDeliveryContext.isResolvable() && agentDeliveryContext.get().unattended();
    }

    public boolean hasDeliveryInfo() {
        if (agentDeliveryContext.isUnsatisfied()) {
            Log.debug("GoogleAuthDeliveryContext: AgentDeliveryContext not available");
            return false;
        }
        return agentDeliveryContext.get().hasDeliveryInfo();
    }
}
