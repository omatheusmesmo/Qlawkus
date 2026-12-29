package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class TransientStateNotStoredTest {

    private static final String TRANSIENT = "The gh command line tool is not authenticated";
    private static final String DURABLE = "User's GitHub handle is omatheusmesmo";

    private FactStore factStore;
    private ChatModel chatModel;

    @BeforeEach
    void setUp() {
        factStore = mock(FactStore.class);
        chatModel = mock(ChatModel.class);
    }

    @Test
    void theRememberToolRefusesAStatementAboutTransientStateAndSaysWhy() {
        RememberFactTool tool = rememberTool();

        String answer = tool.rememberFact(TRANSIENT, null, "chat");

        verify(factStore, never()).store(anyString(), anyMap());
        assertTrue(answer.startsWith("Not stored as a fact"), answer);
    }

    @Test
    void theRememberToolStillStoresADurableFact() {
        rememberTool().rememberFact(DURABLE, null, "chat");

        verify(factStore).store(eq(DURABLE), anyMap());
    }

    @Test
    void theExtractorDropsATransientStatementAndKeepsTheDurableOne() {
        when(chatModel.chat(anyString())).thenReturn("- " + TRANSIENT + "\n- " + DURABLE);
        SemanticExtractorObserver observer = new SemanticExtractorObserver(chatModel, factStore, null, null,
                TransientStateGuard.withDefaults(), new OutsideContent(new ToolAccessRegistry(List.of())));

        observer.extractAndStore(List.<ChatMessage> of(UserMessage.from("status?"), AiMessage.from("ok")));

        ArgumentCaptor<String> stored = ArgumentCaptor.forClass(String.class);
        verify(factStore).store(stored.capture(), anyMap());
        assertEquals(DURABLE, stored.getValue());
    }

    @Test
    void theExtractorPromptTellsTheModelNotToReportTransientState() {
        when(chatModel.chat(anyString())).thenReturn("");
        SemanticExtractorObserver observer = new SemanticExtractorObserver(chatModel, factStore, null, null,
                TransientStateGuard.withDefaults(), new OutsideContent(new ToolAccessRegistry(List.of())));

        observer.extractAndStore(List.<ChatMessage> of(UserMessage.from("hi"), AiMessage.from("hello")));

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(chatModel).chat(prompt.capture());
        assertTrue(prompt.getValue().contains("currently working or authenticated"), prompt.getValue());
    }

    private RememberFactTool rememberTool() {
        return new RememberFactTool(factStore, mock(AgentDeliveryContext.class), TransientStateGuard.withDefaults(),
                new FactLifetimes(Duration.ofHours(72)), new OutsideContent(new ToolAccessRegistry(List.of())));
    }
}
