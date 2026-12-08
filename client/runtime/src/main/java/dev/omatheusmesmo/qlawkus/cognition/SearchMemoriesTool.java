package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.FactStore;

@ApplicationScoped
public class SearchMemoriesTool {

    @Inject
    FactStore factStore;

    @Inject
    AgentConfig agentConfig;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    WorkerMemoryPolicy memoryPolicy;

    @Tool("Search your long-term memory for user preferences, past decisions, or personal context relevant to the conversation. Use this when the topic might relate to something the user told you before.")
    public List<String> searchMemories(
            @P("What to recall from long-term memory about the user, phrased as a search query "
                    + "(a topic, preference, fact, or question), e.g. \"user's GitHub handle\" "
                    + "or \"where the user works\".") String query) {
        if (CrewWorkerRefusal.deniesMemory(delivery, memoryPolicy, MemorySlice.FACTS)) {
            return List.of(CrewWorkerRefusal.notShared(MemorySlice.FACTS));
        }
        return factStore.search(query, agentConfig.memory().maxResults(), agentConfig.memory().minScore());
    }
}
