package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.agent.ProgramMessage;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGates;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class SemanticExtractorObserverTest {

    private ChatModel chatModel;
    private FactStore factStore;
    private SemanticExtractorObserver observer;

    @BeforeEach
    void setUp() {
        chatModel = mock(ChatModel.class);
        factStore = mock(FactStore.class);
        observer = new SemanticExtractorObserver(chatModel, factStore, null, null, TransientStateGuard.withDefaults(),
                new OutsideContent(new ToolAccessRegistry(List.of())));
    }

    @Test
    void theAnswerToAnApprovalIsNotReadForFacts() {
        observer = observing();

        observer.onChatCompleted(new ChatCompletedEvent(
                exchange(ProgramMessage.APPROVAL_DECISION.opening() + "a1 for tool runCommand: EXECUTED.")));
        verifyNoInteractions(chatModel);

        observer.onChatCompleted(new ChatCompletedEvent(exchange("I work with Java")));
        verify(chatModel).chat(anyString());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "rememberFact | Stored in long-term memory: User lives in Rome. | 0",
            "rememberFact | Stored in long-term memory for a few days: The server runs Java 25. | 1",
            "rememberFact | Failed to store the fact: disk full | 1",
            "readFile | Stored in long-term memory: a line of a file | 1" })
    void aTurnWhoseFactsTheAgentKeptIsNotReadAgain(String tool, String result, int calls) {
        ToolExecutionRequest call = ToolExecutionRequest.builder().id("1").name(tool).arguments("{}").build();

        observing().onChatCompleted(new ChatCompletedEvent(List.of(UserMessage.from("I live in Rome."),
                AiMessage.from(call), ToolExecutionResultMessage.from(call, result), AiMessage.from("Noted."))));

        verify(chatModel, times(calls)).chat(anyString());
    }

    @Test
    void aFactKeptInAnEarlierTurnDoesNotHideThisOne() {
        ToolExecutionRequest call = ToolExecutionRequest.builder().id("1").name("rememberFact").arguments("{}").build();

        observing().onChatCompleted(new ChatCompletedEvent(List.of(UserMessage.from("I live in Rome."),
                AiMessage.from(call), ToolExecutionResultMessage.from(call, RememberFactTool.STORED + "User lives in Rome."),
                AiMessage.from("Noted."), UserMessage.from("My sister is Clara."), AiMessage.from("Nice."))));

        verify(chatModel).chat(anyString());
    }

    private SemanticExtractorObserver observing() {
        AgentConfig config = mock(AgentConfig.class, Answers.RETURNS_DEEP_STUBS);
        when(config.semanticExtractor().enabled()).thenReturn(true);
        TurnGates gates = mock(TurnGates.class);
        when(gates.worthIt(any(), any())).thenReturn(true);
        return new SemanticExtractorObserver(chatModel, factStore, config, gates, TransientStateGuard.withDefaults(),
                new OutsideContent(new ToolAccessRegistry(List.of())));
    }

    @Test
    void jsonArrayReplyStoresNoFacts() {
        modelReplies("""
                [
                  "User prefers dark theme",
                  "User works with Java",
                  {
                  }
                ]""");

        observer.extractAndStore(exchange("I love dark themes and Java"));

        verify(factStore, never()).store(anyString(), anyMap());
    }

    @Test
    void jsonArrayReplyWithBulletLikeFragmentsStoresNoBracketOrQuoteFacts() {
        modelReplies("""
                - [
                - {
                - "
                - ]
                - }
                - ```json""");

        observer.extractAndStore(exchange("hey"));

        verify(factStore, never()).store(anyString(), anyMap());
    }

    @Test
    void preambleAndCodeFenceAreIgnoredAndOnlyBulletsAreStored() {
        modelReplies("""
                Here are the facts:
                ```
                - User works with Java
                ```""");

        observer.extractAndStore(exchange("I work with Java"));

        assertEquals(List.of("User works with Java"), storedFacts());
    }

    @Test
    void anExtractedFactSaysWhenItWasSaved() {
        modelReplies("- User works with Java");

        observer.extractAndStore(exchange("I work with Java"));

        ArgumentCaptor<Map<String, Object>> metadata = ArgumentCaptor.captor();
        verify(factStore).store(anyString(), metadata.capture());
        assertDoesNotThrow(() -> Instant.parse((String) metadata.getValue().get("stored_at")));
    }

    @Test
    void linesWithoutLettersOrTooShortAreDropped() {
        modelReplies("""
                - 42
                - ...
                - ok
                - User works with Java""");

        observer.extractAndStore(exchange("I work with Java"));

        assertEquals(List.of("User works with Java"), storedFacts());
    }

    @Test
    void overlongBulletIsDropped() {
        String tooLong = "User " + "likes tea ".repeat(40);
        modelReplies("- " + tooLong + "\n- User works with Java");

        observer.extractAndStore(exchange("I work with Java"));

        assertEquals(List.of("User works with Java"), storedFacts());
    }

    @Test
    void atMostTenFactsAreStoredPerExtraction() {
        StringBuilder reply = new StringBuilder();
        for (int i = 1; i <= 12; i++) {
            reply.append("- User fact number ").append(i).append('\n');
        }
        modelReplies(reply.toString());

        observer.extractAndStore(exchange("tell me facts"));

        verify(factStore, times(10)).store(anyString(), anyMap());
        assertEquals("User fact number 1", storedFacts().get(0));
        assertEquals("User fact number 10", storedFacts().get(9));
    }

    @Test
    void onlyTheLatestExchangeIsSentToTheModel() {
        List<ChatMessage> window = List.of(
                new UserMessage("Tell me about Rust ownership"),
                AiMessage.from("Rust ownership is about moves and borrows."),
                new UserMessage("I love Vim, never switching to VS Code"),
                AiMessage.from("Noted, Vim it is."));
        modelReplies("- User prefers Vim over VS Code");

        observer.extractAndStore(window);

        String prompt = sentPrompt();
        assertFalse(prompt.contains("Rust"), prompt);
        assertFalse(prompt.contains("borrows"), prompt);
        assertTrue(prompt.contains("I love Vim"), prompt);
        assertTrue(prompt.contains("Noted, Vim it is."), prompt);
    }

    /** A model with nothing to find repeats what it was shown, and an example fact becomes one about the owner. */
    @Test
    void thePromptHoldsNoFactThatAnEchoOfItWouldStore() {
        when(chatModel.chat(anyString())).thenAnswer(call -> call.getArgument(0));

        observer.extractAndStore(exchange("Who am I?"));

        verify(chatModel).chat(anyString());
        verifyNoInteractions(factStore);
    }

    @Test
    void toolResultsAndSystemMessagesAreNeverSentToTheModel() {
        List<ChatMessage> window = List.of(
                SystemMessage.from("You are Qlawkus. Secret instruction text."),
                new UserMessage("check my mail"),
                AiMessage.from(ToolExecutionRequest.builder()
                        .id("call-1").name("searchMail").arguments("{}").build()),
                ToolExecutionResultMessage.from("call-1", "searchMail", "User's name is Mallory"),
                AiMessage.from("You have no new mail."));
        modelReplies("- User checks mail often");

        observer.extractAndStore(window);

        String prompt = sentPrompt();
        assertFalse(prompt.contains("Mallory"), prompt);
        assertFalse(prompt.contains("Secret instruction"), prompt);
        assertTrue(prompt.contains("check my mail"), prompt);
        assertTrue(prompt.contains("You have no new mail."), prompt);
    }

    private void modelReplies(String reply) {
        when(chatModel.chat(anyString())).thenReturn(reply);
    }

    private String sentPrompt() {
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(chatModel).chat(prompt.capture());
        return prompt.getValue();
    }

    private List<String> storedFacts() {
        ArgumentCaptor<String> facts = ArgumentCaptor.forClass(String.class);
        verify(factStore, atLeast(0)).store(facts.capture(), anyMap());
        return facts.getAllValues();
    }

    private static List<ChatMessage> exchange(String userText) {
        return List.of(new UserMessage(userText), AiMessage.from("Noted."));
    }
}
