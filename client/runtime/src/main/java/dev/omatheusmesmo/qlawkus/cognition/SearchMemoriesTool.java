package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.data.segment.TextSegment;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.FactStore;

@ApplicationScoped
public class SearchMemoriesTool {

    private final FactStore factStore;
    private final AgentConfig agentConfig;
    private final AgentDeliveryContext delivery;
    private final WorkerMemoryPolicy memoryPolicy;
    private final OutageRecall outage;

    @Inject
    public SearchMemoriesTool(FactStore factStore, AgentConfig agentConfig, AgentDeliveryContext delivery,
            WorkerMemoryPolicy memoryPolicy, OutageRecall outage) {
        this.factStore = factStore;
        this.agentConfig = agentConfig;
        this.delivery = delivery;
        this.memoryPolicy = memoryPolicy;
        this.outage = outage;
    }

    @Tool("Search your long-term memory for user preferences, past decisions, or personal context relevant to the conversation. Use this when the topic might relate to something the user told you before. When two results disagree, the one saved last is right.")
    public List<String> searchMemories(
            @P("What to recall from long-term memory about the user, phrased as a search query "
                    + "(a topic, preference, fact, or question), e.g. \"user's GitHub handle\" "
                    + "or \"where the user works\".") String query) {
        if (CrewWorkerRefusal.deniesMemory(delivery, memoryPolicy, MemorySlice.FACTS)) {
            return List.of(CrewWorkerRefusal.notShared(MemorySlice.FACTS));
        }
        return found(query).stream().map(SearchMemoriesTool::dated).toList();
    }

    private List<TextSegment> found(String query) {
        try {
            return factStore.searchFacts(query, agentConfig.memory().maxResults(), agentConfig.memory().minScore());
        } catch (RuntimeException failure) {
            return outage.recall(query, failure);
        }
    }

    private static String dated(TextSegment fact) {
        String savedAt = fact.metadata().getString(FactStore.STORED_AT);
        String text = OutsideMemoryRetriever.textOf(fact);
        return savedAt == null ? text : text + " (saved " + savedAt + ")";
    }
}
