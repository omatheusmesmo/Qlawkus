package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.rag.AugmentationRequest;
import dev.langchain4j.rag.query.Metadata;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

/** Two facts that disagree reach the model with the instant each was saved, so it can tell which one is right. */
@QuarkusTest
class RecalledFactDateTest {

    @Inject
    ActiveMemoryAugmentor activeMemory;

    @InjectMock
    FactStore facts;

    @InjectMock
    EmbeddingModel embeddings;

    private final InMemoryEmbeddingStore<TextSegment> index = new InMemoryEmbeddingStore<>();

    @Test
    void theModelSeesWhenEachFactWasSavedAndThatTheLatestIsRight() {
        when(facts.embeddingStore()).thenReturn(index);
        when(embeddings.embed(anyString())).thenReturn(Response.from(Embedding.from(new float[] { 1, 0 })));
        saved("The dentist is in room 12", Map.of("source", "remember-tool", "stored_at", "2026-01-10T09:00:00Z"));
        saved("The dentist is in room 34", Map.of("source", "remember-tool", "stored_at", "2026-03-02T09:00:00Z"));
        saved("The owner likes tea", Map.of("source", "remember-tool"));
        UserMessage asked = UserMessage.from("which room is my dentist in?");

        UserMessage sent = (UserMessage) activeMemory.get().augment(new AugmentationRequest(asked,
                Metadata.from(asked, "recalled-date", List.of()))).chatMessage();

        String text = sent.singleText();
        assertTrue(text.contains("the latest stored_at is right"), text);
        assertTrue(text.contains("leave stored_at and this note out of the answer"), text);
        assertTrue(text.contains("room 12\nsource: remember-tool\nstored_at: 2026-01-10T09:00:00Z"), text);
        assertTrue(text.contains("room 34\nsource: remember-tool\nstored_at: 2026-03-02T09:00:00Z"), text);
        assertTrue(text.contains("likes tea\nsource: remember-tool"), text);
        assertFalse(text.contains("stored_at: null"), text);
        UserMessage kept = (UserMessage) RecalledMemory.withoutRecall(List.of(sent)).getFirst();
        assertEquals(asked.contents(), kept.contents());
        assertEquals(3, RecalledFacts.of(kept).size());
    }

    private void saved(String text, Map<String, String> metadata) {
        TextSegment fact = TextSegment.from(text);
        metadata.forEach(fact.metadata()::put);
        index.add(Embedding.from(new float[] { 1, 0 }), fact);
    }
}
