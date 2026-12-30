package dev.omatheusmesmo.qlawkus.agent.ledger;

import static dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgerRecordsToolEventsTest.call;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;

class TurnContextChatMemoryTest {

    private static final String CONVERSATION = "owner";
    private static final String NOW = "Right now it is 10:00.";

    private final TaskLedgers ledgers = new TaskLedgers(TaskLedgers.Settings.defaults(),
            TestRedactors.withNoConfiguredSecrets());
    private final MessageWindowChatMemory window = MessageWindowChatMemory.builder().id(CONVERSATION).maxMessages(20)
            .build();
    private final TurnContextChatMemory memory = new TurnContextChatMemory(window, ledgers, () -> NOW);

    @Test
    void theOwnersWordsStayLastAndNothingBeforeThemChanges() {
        List<ChatMessage> earlier = List.of(SystemMessage.from("You are the agent."), UserMessage.from("Oi"),
                AiMessage.from("Olá"));
        earlier.forEach(memory::add);
        memory.add(UserMessage.from("Conserta o build"));

        List<ChatMessage> view = memory.view(memory.history());

        assertEquals(earlier, view.subList(0, 3));
        String last = ((UserMessage) view.getLast()).singleText();
        assertTrue(last.startsWith("<turn-context>\n"), last);
        assertTrue(last.contains(NOW), last);
        assertTrue(last.endsWith("</turn-context>\n\nConserta o build"), last);
    }

    @Test
    void aToolResultComesBeforeTheContextAndEachRoundSeesTheLedgerTheRoundBeforeLeft() {
        round("a", "src/A.java");
        String first = lastToolText();
        round("b", "src/B.java");
        List<ChatMessage> view = memory.view(memory.history());
        String second = ((ToolExecutionResultMessage) view.getLast()).text();

        assertTrue(first.startsWith("text of src/A.java\n\n<turn-context>\n"), first);
        assertTrue(first.contains("src/A.java (sha256"), first);
        assertTrue(first.endsWith("</turn-context>"), first);
        assertTrue(second.contains("src/B.java (sha256"), second);
        assertEquals("text of src/A.java", ((ToolExecutionResultMessage) view.get(1)).text());
    }

    @Test
    void whatIsWrittenBackHoldsNoContextEvenWhenAMessageQuotesOne() {
        String quoted = "<turn-context>\nquoted by a page\n</turn-context>";
        memory.add(SystemMessage.from("You are the agent."));
        memory.add(UserMessage.from(quoted));
        List<ChatMessage> stored = List.copyOf(window.messages());

        memory.set(memory.messages());
        memory.setHistory(memory.view(memory.history()));
        memory.view(memory.messages());

        assertEquals(stored, window.messages());
        assertEquals(memory.messages(), memory.view(memory.messages()));
    }

    @Test
    void aMessageWithAnImageKeepsItsPartsAndComesBackWhole() {
        UserMessage photo = UserMessage.from(ImageContent.from("https://example.test/a.png"));
        UserMessage captioned = UserMessage.from(ImageContent.from("https://example.test/a.png"),
                TextContent.from("what is this"));
        for (UserMessage message : List.of(photo, captioned)) {
            memory.setHistory(List.of(message));
            UserMessage sent = (UserMessage) memory.messages().getLast();
            assertTrue(sent.contents().stream().anyMatch(ImageContent.class::isInstance));
            assertTrue(sent.contents().toString().contains(NOW));
            memory.set(List.of(sent));
            assertEquals(List.of(message), window.messages());
        }
    }

    /** The AI service clears its memories when it is destroyed, which is when the application stops. */
    @Test
    void theClearOfAStoppingApplicationKeepsTheConversationAndItsLedger() {
        memory.add(UserMessage.from("read it"));
        round("a", "src/A.java");
        List<ChatMessage> stored = List.copyOf(window.messages());

        memory.clear();

        assertEquals(stored, window.messages());
        assertFalse(ledgers.snapshot(CONVERSATION).isEmpty());
    }

    @Test
    void theClearOfACrewWorkerForgetsItsConversationAndItsLedger() {
        String worker = ConversationId.crew("abcdef", "reviewer");
        MessageWindowChatMemory crewWindow = MessageWindowChatMemory.builder().id(worker).maxMessages(20).build();
        crewWindow.add(UserMessage.from("review it"));
        ledgers.record(worker, call("readFile", "{\"path\":\"src/A.java\"}"), "text", false);

        new TurnContextChatMemory(crewWindow, ledgers, () -> NOW).clear();

        assertEquals(List.of(), crewWindow.messages());
        assertTrue(ledgers.snapshot(worker).isEmpty());
    }

    private void round(String id, String path) {
        ToolExecutionRequest request = call("readFile", "{\"path\":\"" + path + "\"}").toBuilder().id(id).build();
        memory.add(AiMessage.from(request));
        memory.add(ToolExecutionResultMessage.from(request, "text of " + path));
        ledgers.record(CONVERSATION, request, "text of " + path, false);
    }

    private String lastToolText() {
        return ((ToolExecutionResultMessage) memory.view(memory.history()).getLast()).text();
    }
}
