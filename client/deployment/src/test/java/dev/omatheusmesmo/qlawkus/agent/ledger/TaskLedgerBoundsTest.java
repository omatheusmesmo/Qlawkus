package dev.omatheusmesmo.qlawkus.agent.ledger;

import static dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgerRecordsToolEventsTest.call;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;

class TaskLedgerBoundsTest {

    private static final String CONVERSATION = "owner";
    private static final String CONTENT_MARKER = "CONTENT-THAT-MUST-NOT-BE-KEPT";

    private final TaskLedgers.Settings settings = TaskLedgers.Settings.defaults();
    private final TaskLedgers ledgers = new TaskLedgers(settings, TestRedactors.withNoConfiguredSecrets());

    @Test
    void everyListAndFieldStaysUnderItsCap() {
        String longPath = "src/" + "deep/".repeat(200) + "File.java";
        for (int i = 0; i < 50; i++) {
            ledgers.record(CONVERSATION, call("readFile", "{\"path\":\"" + i + longPath + "\"}"),
                    CONTENT_MARKER + i, false);
            ledgers.record(CONVERSATION, call("editFile", "{\"path\":\"" + i + longPath + "\"}"), "edited", false);
            ledgers.record(CONVERSATION, call("runCommand", "{\"command\":\"mvn test " + "-q ".repeat(300) + "\"}"),
                    new CommandResult("[ERROR] " + "x".repeat(2000) + "\n", "", 1, 1, false).toString(), false);
        }

        TaskLedger.Snapshot ledger = ledgers.snapshot(CONVERSATION).orElseThrow();

        assertEquals(settings.maxEntries(), ledger.filesRead().size());
        assertEquals(settings.maxEntries(), ledger.filesEdited().size());
        assertEquals(settings.maxEntries(), ledger.commands().size());
        assertEquals(150, ledger.commands().getLast().step());
        ledger.filesRead().forEach(read -> assertTrue(read.path().length() <= settings.maxFieldChars()));
        ledger.filesEdited().forEach(edit -> assertTrue(edit.path().length() <= settings.maxFieldChars()));
        ledger.commands().forEach(command -> {
            assertTrue(command.line().length() <= settings.maxFieldChars());
            assertTrue(command.failingLine().length() <= settings.maxFieldChars());
        });
        String block = ledgers.render(CONVERSATION, List.of(UserMessage.from("y".repeat(5000)))).orElseThrow();
        assertTrue(block.length() <= settings.maxRenderChars(), "rendered " + block.length() + " chars");
        assertTrue(block.endsWith("</task-ledger>"), block);
    }

    @Test
    void aReadKeepsTheHashOfTheContentNeverTheContent() {
        ledgers.record(CONVERSATION, call("readFile", "{\"path\":\"src/A.java\"}"), CONTENT_MARKER, false);

        TaskLedger.Snapshot ledger = ledgers.snapshot(CONVERSATION).orElseThrow();
        String block = ledgers.render(CONVERSATION, List.of(UserMessage.from("read A"))).orElseThrow();

        assertFalse(ledger.toString().contains(CONTENT_MARKER), ledger.toString());
        assertFalse(block.contains(CONTENT_MARKER), block);
        assertTrue(block.contains(TaskLedger.hash(CONTENT_MARKER)), block);
    }

    @Test
    void theNumberOfConversationsKeptIsBounded() {
        for (int i = 0; i < settings.maxConversations() + 10; i++) {
            ledgers.record("conversation-" + i, call("readFile", "{\"path\":\"a\"}"), "x", false);
        }

        assertTrue(ledgers.snapshot("conversation-0").isEmpty());
        assertTrue(ledgers.snapshot("conversation-" + (settings.maxConversations() + 9)).isPresent());
    }
}
