package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class FactSourceRecordedTest {

    private static final Duration TTL = Duration.ofHours(48);
    private static final String FACT = "User's staging server listens on port 5433";

    private static final String CHAT = "chat";

    private final OutsideContent outside = new OutsideContent(new ToolAccessRegistry(List.of()));
    private FactStore factStore;

    @BeforeEach
    void setUp() {
        factStore = mock(FactStore.class);
        outside.shown(CHAT, List.of(UserMessage.from("remember where staging listens")));
    }

    @Test
    void aFactTheOwnerAsksForIsRecordedAsTheOwnersAndNeverExpires() {
        rememberTool().rememberFact(FACT, null, CHAT);

        Map<String, Object> metadata = storedMetadata();
        assertEquals(MemorySource.REMEMBER_TOOL.value(), metadata.get("source"));
        assertEquals(FactOrigin.OWNER.value(), metadata.get(FactOrigin.KEY));
        assertFalse(metadata.containsKey(FactExpiry.KEY));
    }

    /** The answer is a text either way, so a call that stored nothing has to say so. */
    @Test
    void aCallThatStoresNothingIsReported() {
        assertEquals(Optional.empty(), outcomeOf(FACT));
        assertEquals(Optional.of(ToolOutcome.REFUSED), outcomeOf(" "));
        assertEquals(Optional.of(ToolOutcome.REFUSED), outcomeOf("The API token has expired"));
        doThrow(new IllegalStateException("disk full")).when(factStore).store(anyString(), any());
        assertEquals(Optional.of(ToolOutcome.ERROR), outcomeOf(FACT));
    }

    private Optional<ToolOutcome> outcomeOf(String fact) {
        try (ToolCallOutcome call = ToolCallOutcome.open()) {
            rememberTool().rememberFact(fact, null, CHAT);
            return call.reported();
        }
    }

    @Test
    void aFactTheAgentObservedGetsTheDefaultExpiry() {
        Instant before = Instant.now();

        rememberTool().rememberFact(FACT, "observed", CHAT);

        Map<String, Object> metadata = storedMetadata();
        assertEquals(FactOrigin.OBSERVED.value(), metadata.get(FactOrigin.KEY));
        Instant validUntil = FactExpiry.validUntil(Map.of(FactExpiry.KEY, metadata.get(FactExpiry.KEY).toString()))
                .orElseThrow();
        assertTrue(!validUntil.isBefore(before.plus(TTL).minusSeconds(1)), validUntil.toString());
        assertTrue(!validUntil.isAfter(Instant.now().plus(TTL).plusSeconds(1)), validUntil.toString());
    }

    @Test
    void anOriginTheModelInventsIsTreatedAsTheOwnersSoNothingExpiresByMistake() {
        rememberTool().rememberFact(FACT, "probably", CHAT);

        Map<String, Object> metadata = storedMetadata();
        assertEquals(FactOrigin.OWNER.value(), metadata.get(FactOrigin.KEY));
        assertNull(metadata.get(FactExpiry.KEY));
    }

    @Test
    void aFactTheExtractorInfersIsRecordedAsInferredAndNeverExpires() {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.chat(anyString())).thenReturn("- " + FACT);
        SemanticExtractorObserver observer = new SemanticExtractorObserver(chatModel, factStore, null, null,
                TransientStateGuard.withDefaults(), outside);

        observer.extractAndStore(List.<ChatMessage> of(UserMessage.from("hi"), AiMessage.from("hello")));

        Map<String, Object> metadata = storedMetadata();
        assertEquals(MemorySource.SEMANTIC_EXTRACTOR.value(), metadata.get("source"));
        assertEquals(FactOrigin.INFERRED.value(), metadata.get(FactOrigin.KEY));
        assertFalse(metadata.containsKey(FactExpiry.KEY));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> storedMetadata() {
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(factStore).store(eq(FACT), captor.capture());
        return captor.getValue();
    }

    private RememberFactTool rememberTool() {
        return new RememberFactTool(factStore, mock(AgentDeliveryContext.class), TransientStateGuard.withDefaults(),
                new FactLifetimes(TTL), outside);
    }
}
