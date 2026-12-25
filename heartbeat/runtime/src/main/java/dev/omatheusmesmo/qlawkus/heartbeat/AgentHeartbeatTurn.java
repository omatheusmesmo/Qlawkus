package dev.omatheusmesmo.qlawkus.heartbeat;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.session.SessionOrigin;
import dev.omatheusmesmo.qlawkus.session.SessionRequest;
import dev.omatheusmesmo.qlawkus.session.SessionResolver;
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
    private final SessionResolver sessions;

    @Inject
    public AgentHeartbeatTurn(AgentRunner agent, AgentDeliveryContext delivery, WorkingMemoryStore memory,
            SessionResolver sessions) {
        this.agent = agent;
        this.delivery = delivery;
        this.memory = memory;
        this.sessions = sessions;
    }

    @Override
    public String run(String prompt, TaskDestination destination) {
        ManagedContext requests = Arc.container().requestContext();
        boolean activated = !requests.isActive();
        if (activated) {
            requests.activate();
        }
        String conversation = sessions.resolve(SessionRequest.of(SessionOrigin.HEARTBEAT)).id();
        delivery.set(conversation, destination == null ? null : destination.providerId(),
                destination == null ? null : destination.chatId(), true);
        try {
            memory.deleteMessages(conversation);
            return WorkloadContext.callAs(WorkloadContext.BATCH, () -> agent.chat(conversation, prompt));
        } finally {
            delivery.clear();
            clearConversation(conversation);
            if (activated) {
                requests.terminate();
            }
        }
    }

    private void clearConversation(String conversation) {
        try {
            memory.deleteMessages(conversation);
        } catch (RuntimeException failure) {
            Log.warnf("Could not clear the heartbeat conversation (%s)", failure.getClass().getSimpleName());
        }
    }
}
