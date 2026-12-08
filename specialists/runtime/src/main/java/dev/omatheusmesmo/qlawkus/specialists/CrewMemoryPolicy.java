package dev.omatheusmesmo.qlawkus.specialists;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.cognition.MemorySlice;
import dev.omatheusmesmo.qlawkus.cognition.WorkerMemoryPolicy;

/**
 * A crew worker sees a slice of the owner's memory only when its task listed it. A worker whose grant cannot
 * be found (the crew ended, or the id is not one this service started) sees nothing, like a worker whose
 * task listed no memory.
 */
@ApplicationScoped
public class CrewMemoryPolicy implements WorkerMemoryPolicy {

    private final CrewService crews;

    @Inject
    CrewMemoryPolicy(CrewService crews) {
        this.crews = crews;
    }

    @Override
    public boolean allows(String memoryId, MemorySlice slice) {
        if (!ConversationId.isCrew(memoryId)) {
            return true;
        }
        return crews.grantOf(memoryId).map(grant -> grant.memory().contains(slice)).orElse(false);
    }
}
