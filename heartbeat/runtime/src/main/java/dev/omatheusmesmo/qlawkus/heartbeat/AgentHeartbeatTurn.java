package dev.omatheusmesmo.qlawkus.heartbeat;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import io.quarkus.arc.Arc;
import io.quarkus.arc.DefaultBean;
import io.quarkus.arc.ManagedContext;
import io.quarkus.logging.Log;

/**
 * The heartbeat as a real agent turn, with the agent's tools. It runs in a conversation of its own that is
 * emptied before and after each run, so a beat starts from nothing and leaves nothing in the owner's thread
 * or in the journal, and on the {@code batch} workload, so a provider that is slow for the heartbeat cannot
 * open the breaker the owner's next message goes through.
 *
 * <p>
 * The delivery context carries the bound owner chat, which is where a tool that asks for the owner's
 * approval or shares a file sends it.
 */
@DefaultBean
@ApplicationScoped
public class AgentHeartbeatTurn implements HeartbeatTurn {

    private final AgentRunner agent;
    private final AgentDeliveryContext delivery;
    private final WorkingMemoryStore memory;

    @Inject
    public AgentHeartbeatTurn(AgentRunner agent, AgentDeliveryContext delivery, WorkingMemoryStore memory) {
        this.agent = agent;
        this.delivery = delivery;
        this.memory = memory;
    }

    @Override
    public String run(String prompt, TaskDestination destination) {
        ManagedContext requests = Arc.container().requestContext();
        boolean activated = !requests.isActive();
        if (activated) {
            requests.activate();
        }
        delivery.set(ConversationId.HEARTBEAT, destination == null ? null : destination.providerId(),
                destination == null ? null : destination.chatId(), true);
        try {
            memory.deleteMessages(ConversationId.HEARTBEAT);
            return WorkloadContext.callAs(WorkloadContext.BATCH, () -> agent.chat(ConversationId.HEARTBEAT, prompt));
        } finally {
            delivery.clear();
            clearConversation();
            if (activated) {
                requests.terminate();
            }
        }
    }

    private void clearConversation() {
        try {
            memory.deleteMessages(ConversationId.HEARTBEAT);
        } catch (RuntimeException failure) {
            Log.warnf("Could not clear the heartbeat conversation (%s)", failure.getClass().getSimpleName());
        }
    }
}
