package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;

@ApplicationScoped
public class SearchTranscriptsTool {

    @Inject
    FactStore factStore;

    @Inject
    AgentConfig agentConfig;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    WorkerMemoryPolicy memoryPolicy;

    @Tool("""
            Search what was actually said in past conversations (raw transcripts), to recall a specific \
            exchange, decision, or detail the owner mentioned before. Use this when the owner references \
            something from an earlier conversation and it isn't already in your context — this is finer \
            grained than your long-term facts.""")
    public List<String> searchTranscripts(
            @P("What to find from past conversations, phrased as a search query") String query) {
        if (CrewWorkerRefusal.deniesMemory(delivery, memoryPolicy, MemorySlice.TRANSCRIPTS)) {
            return List.of(CrewWorkerRefusal.notShared(MemorySlice.TRANSCRIPTS));
        }
        return factStore.searchBySource(query, MemorySource.TRANSCRIPT.value(),
                agentConfig.transcriptSearch().maxResults(), agentConfig.transcriptSearch().minScore());
    }
}
