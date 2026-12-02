package dev.omatheusmesmo.qlawkus.cognition;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Without the specialists extension there are no crews, so this policy only keeps a stray worker conversation
 * away from the owner's memory and never narrows anything else.
 */
@DefaultBean
@ApplicationScoped
public class DefaultWorkerMemoryPolicy implements WorkerMemoryPolicy {

    @Override
    public boolean allows(String memoryId, MemorySlice slice) {
        return !ConversationId.isCrew(memoryId);
    }
}
