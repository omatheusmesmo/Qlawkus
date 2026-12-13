package dev.omatheusmesmo.qlawkus.agent.ledger;

import static dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgerRecordsToolEventsTest.call;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;
import java.util.List;
import org.junit.jupiter.api.Test;

class LedgerChatMemoryTest {

    private static final String CONVERSATION = "owner";

    private final TaskLedgers ledgers = new TaskLedgers(TaskLedgers.Settings.defaults(),
            TestRedactors.withNoConfiguredSecrets());

    @Test
    void theViewCarriesTheCurrentLedgerAfterThePersonaAndTheStoreNeverDoes() {
        MessageWindowChatMemory window = MessageWindowChatMemory.builder().id(CONVERSATION).maxMessages(20).build();
        LedgerChatMemory memory = new LedgerChatMemory(window, ledgers);
        memory.add(SystemMessage.from("You are the agent."));
        memory.add(UserMessage.from("Fix the build"));

        assertEquals("You are the agent.", system(memory.view(memory.history())));

        ledgers.record(CONVERSATION, call("readFile", "{\"path\":\"src/A.java\"}"), "x", false);
        List<ChatMessage> first = memory.view(memory.history());
        ledgers.record(CONVERSATION, call("readFile", "{\"path\":\"src/B.java\"}"), "y", false);
        List<ChatMessage> second = memory.view(memory.history());

        assertTrue(system(first).startsWith("You are the agent.\n\n<task-ledger>"), system(first));
        assertFalse(system(first).contains("src/B.java"), system(first));
        assertTrue(system(second).contains("src/B.java"), system(second));

        memory.set(memory.messages());
        memory.setHistory(memory.view(memory.history()));

        assertEquals("You are the agent.", system(window.messages()));
        assertEquals(1, countBlocks(system(memory.messages())));
    }

    @Test
    void clearingTheMemoryClearsTheLedger() {
        LedgerChatMemory memory = new LedgerChatMemory(
                MessageWindowChatMemory.builder().id(CONVERSATION).maxMessages(20).build(), ledgers);
        ledgers.record(CONVERSATION, call("readFile", "{\"path\":\"src/A.java\"}"), "x", false);

        memory.clear();

        assertTrue(ledgers.snapshot(CONVERSATION).isEmpty());
    }

    private static String system(List<ChatMessage> messages) {
        return messages.stream().filter(SystemMessage.class::isInstance).map(SystemMessage.class::cast)
                .findFirst().orElseThrow().text();
    }

    private static int countBlocks(String text) {
        return text.split("<task-ledger>", -1).length - 1;
    }
}
