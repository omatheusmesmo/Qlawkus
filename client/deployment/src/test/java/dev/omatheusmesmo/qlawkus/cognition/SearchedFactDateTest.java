package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.guard.canary.Canary;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactStore;
import tools.jackson.databind.json.JsonMapper;

/** Two facts that disagree leave the search tool with the instant each was saved, as they do in active memory. */
class SearchedFactDateTest {

    @TempDir
    Path tempDir;

    @Test
    void aFoundFactSaysWhenItWasSaved() {
        MarkdownFactStore facts = new MarkdownFactStore(tempDir.toString(), sameVectorForAll(), JsonMapper.builder().build());
        facts.load();
        facts.store("The dentist is in room 12", Map.of("source", "remember-tool", "stored_at", "2026-01-10T09:00:00Z"));
        facts.store("The dentist is in room 34", Map.of("source", "remember-tool", "stored_at", "2026-03-02T09:00:00Z"));
        facts.store("The owner likes tea", Map.of("source", "semantic-extractor"));

        AgentConfig config = fiveResults();
        SearchMemoriesTool tool = new SearchMemoriesTool(facts, config, new AgentDeliveryContext(),
                mock(WorkerMemoryPolicy.class), new OutageRecall(facts, config), Canary.off());

        assertEquals(Set.of("The dentist is in room 12 (saved 2026-01-10T09:00:00Z)",
                "The dentist is in room 34 (saved 2026-03-02T09:00:00Z)",
                "The owner likes tea"), Set.copyOf(tool.searchMemories("which room is my dentist in?")));
    }

    private static AgentConfig fiveResults() {
        AgentConfig config = mock(AgentConfig.class);
        AgentConfig.Memory memory = mock(AgentConfig.Memory.class);
        when(config.memory()).thenReturn(memory);
        when(memory.maxResults()).thenReturn(5);
        when(config.activeMemory()).thenReturn(mock(AgentConfig.ActiveMemory.class));
        return config;
    }

    private static EmbeddingModel sameVectorForAll() {
        EmbeddingModel model = mock(EmbeddingModel.class);
        Response<Embedding> vector = Response.from(Embedding.from(new float[] { 1, 0 }));
        when(model.embed(anyString())).thenReturn(vector);
        when(model.embed(any(TextSegment.class))).thenReturn(vector);
        return model;
    }
}
