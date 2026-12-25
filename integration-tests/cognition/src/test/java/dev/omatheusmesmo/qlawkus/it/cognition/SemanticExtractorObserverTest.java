package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.TimeUnit;

import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.omatheusmesmo.qlawkus.cognition.ChatCompletedEvent;
import dev.omatheusmesmo.qlawkus.cognition.SemanticExtractorObserver;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGate;
import dev.omatheusmesmo.qlawkus.store.pg.EmbeddingRepository;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@ConnectWireMock
class SemanticExtractorObserverTest {

    WireMock wiremock;

    @InjectMock
    ChatModel chatModel;

    @Inject
    SemanticExtractorObserver observer;

    @Inject
    EmbeddingModel embeddingModel;

    @Inject
    EmbeddingStore<TextSegment> embeddingStore;

    @Inject
    EmbeddingRepository embeddingRepository;

    @InjectMock
    TurnGate turnGate;

    @Inject
    Event<ChatCompletedEvent> chatCompleted;

    @BeforeEach
    void stubTheModel() {
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
    }

    @Test
    void onChatCompleted_gateSaysNo_modelIsNeverCalled() throws Exception {
        fireChatCompleted(new UserMessage("I love Vim"), AiMessage.from("Noted."));

        verify(turnGate).worthIt(argThat(q -> "durable-fact".equals(q.id())), anyList());
        verify(chatModel, never()).chat(anyString());
    }

    @Test
    void onChatCompleted_gateSaysYes_extractionRunsAsBefore() throws Exception {
        when(turnGate.worthIt(argThat(q -> "durable-fact".equals(q.id())), anyList())).thenReturn(true);
        when(chatModel.chat(anyString())).thenReturn("");

        fireChatCompleted(new UserMessage("I love Vim"), AiMessage.from("Noted."));

        verify(chatModel).chat(anyString());
    }

    private void fireChatCompleted(ChatMessage... messages) throws Exception {
        chatCompleted.fireAsync(new ChatCompletedEvent(List.of(messages)))
                .toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    @AfterEach
    @Transactional
    void cleanup() {
        embeddingRepository.deleteAll();
    }

    @Test
    void extractAndStore_storesFactsInVectorStore() {
        when(chatModel.chat(anyString())).thenReturn("- User prefers Vim over VS Code\n- User codes in Rust");

        List<ChatMessage> messages = List.of(
                new UserMessage("I love Vim, never switching to VS Code"),
                AiMessage.from("Noted! Vim is a great editor."));

        observer.extractAndStore(messages);

        Embedding queryEmbedding = embeddingModel.embed("editor preference Vim VS Code").content();
        EmbeddingSearchResult<TextSegment> results = embeddingStore.search(
                EmbeddingSearchRequest.builder()
                        .queryEmbedding(queryEmbedding)
                        .maxResults(10)
                        .minScore(0.5)
                        .build());

        assertFactFound(results, "Vim");

        Embedding rustQuery = embeddingModel.embed("programming language Rust").content();
        EmbeddingSearchResult<TextSegment> rustResults = embeddingStore.search(
                EmbeddingSearchRequest.builder()
                        .queryEmbedding(rustQuery)
                        .maxResults(10)
                        .minScore(0.5)
                        .build());

        assertFactFound(rustResults, "Rust");
    }

    @Test
    void extractAndStore_storesMetadataWithSource() {
        when(chatModel.chat(anyString())).thenReturn("- User's name is Matheus");

        List<ChatMessage> messages = List.of(
                new UserMessage("My name is Matheus"),
                AiMessage.from("Nice to meet you, Matheus!"));

        observer.extractAndStore(messages);

        Embedding queryEmbedding = embeddingModel.embed("user name Matheus").content();
        EmbeddingSearchResult<TextSegment> results = embeddingStore.search(
                EmbeddingSearchRequest.builder()
                        .queryEmbedding(queryEmbedding)
                        .maxResults(10)
                        .minScore(0.5)
                        .build());

        boolean hasSource = results.matches().stream()
                .anyMatch(m -> "semantic-extractor".equals(m.embedded().metadata().getString("source")));
        assertTrue(hasSource, "Expected metadata source=semantic-extractor");
    }

    @Test
    void extractAndStore_handlesEmptyResponse() {
        when(chatModel.chat(anyString())).thenReturn("");

        List<ChatMessage> messages = List.of(new UserMessage("hello"));

        assertDoesNotThrow(() -> observer.extractAndStore(messages));
        verify(chatModel).chat(anyString());
    }

    @Test
    void extractAndStore_handlesException() {
        when(chatModel.chat(anyString())).thenThrow(new RuntimeException("LLM unavailable"));

        List<ChatMessage> messages = List.of(new UserMessage("hello"));

        assertDoesNotThrow(() -> observer.extractAndStore(messages));
        verify(chatModel).chat(anyString());
    }

    private void assertFactFound(EmbeddingSearchResult<TextSegment> results, String keyword) {
        boolean found = results.matches().stream()
                .map(EmbeddingMatch::embedded)
                .map(TextSegment::text)
                .anyMatch(text -> text.toLowerCase().contains(keyword.toLowerCase()));
        assertTrue(found, "Expected to find fact containing '" + keyword + "' but found: " +
                results.matches().stream().map(m -> m.embedded().text()).toList());
    }
}
