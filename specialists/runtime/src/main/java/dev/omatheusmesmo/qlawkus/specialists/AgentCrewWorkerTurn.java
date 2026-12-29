package dev.omatheusmesmo.qlawkus.specialists;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkus.arc.Arc;
import io.quarkus.arc.DefaultBean;
import io.quarkus.arc.ManagedContext;
import io.quarkus.logging.Log;

/**
 * A worker as a real agent turn, built like the heartbeat's: its own conversation, emptied before and
 * after, the {@code crew} workload, and a delivery context carrying the chat that started the crew, which
 * is where its approval requests go.
 */
@DefaultBean
@ApplicationScoped
public class AgentCrewWorkerTurn implements CrewWorkerTurn {

    private final AgentRunner agent;
    private final AgentDeliveryContext delivery;
    private final WorkingMemoryStore memory;
    private final ChatMemoryProvider chatMemories;
    private final OutsideContent outside;

    @Inject
    public AgentCrewWorkerTurn(
            AgentRunner agent,
            AgentDeliveryContext delivery,
            WorkingMemoryStore memory,
            ChatMemoryProvider chatMemories,
            OutsideContent outside) {
        this.agent = agent;
        this.delivery = delivery;
        this.memory = memory;
        this.chatMemories = chatMemories;
        this.outside = outside;
    }

    @Override
    public String run(String conversation, String prompt, CrewOrigin origin) {
        ManagedContext requests = Arc.container().requestContext();
        boolean activated = !requests.isActive();
        if (activated) {
            requests.activate();
        }
        delivery.set(conversation, origin.providerId(), origin.chatId(), true);
        try {
            forget(conversation);
            return WorkloadContext.callAs(WorkloadContext.CREW, () -> agent.chat(conversation, prompt));
        } finally {
            clearCancellationInterrupt();
            delivery.clear();
            forget(conversation);
            if (activated) {
                requests.terminate();
            }
        }
    }

    @Override
    public boolean readOutside(String conversation) {
        return outside.sinceTheOwnerWrote(conversation).isPresent();
    }

    /**
     * Clears the interrupt a timeout or a cancellation leaves on this thread, so the cleanup below and any
     * thread that is reused do not run interrupted.
     */
    private static void clearCancellationInterrupt() {
        Thread.interrupted();
    }

    @Override
    public void forget(String conversation) {
        try {
            ChatMemory chatMemory = chatMemories.get(conversation);
            if (chatMemory != null) {
                chatMemory.clear();
            }
        } catch (RuntimeException failure) {
            Log.warnf("Could not clear a crew worker chat memory (%s)", failure.getClass().getSimpleName());
        }
        try {
            memory.deleteMessages(conversation);
        } catch (RuntimeException failure) {
            Log.warnf("Could not clear a crew worker conversation (%s)", failure.getClass().getSimpleName());
        }
    }
}
