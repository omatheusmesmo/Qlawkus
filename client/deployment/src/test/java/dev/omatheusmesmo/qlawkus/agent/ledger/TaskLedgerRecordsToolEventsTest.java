package dev.omatheusmesmo.qlawkus.agent.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;

class TaskLedgerRecordsToolEventsTest {

    private static final String CONVERSATION = "owner";

    private final TaskLedgers ledgers = new TaskLedgers(TaskLedgers.Settings.defaults(),
            TestRedactors.withNoConfiguredSecrets());

    @Test
    void aReadAnEditAndAFailingBuildBecomeEntriesAndAShellPullRequestIsNotCreated() {
        ledgers.record(CONVERSATION, call("readFile", "{\"path\":\"src/Reminder.java\"}"), "class Reminder {}", false);
        ledgers.record(CONVERSATION, call("editFile", "{\"path\":\"src/Reminder.java\",\"oldText\":\"a\"}"),
                "edited", false);
        ledgers.record(CONVERSATION, call("runCommand", "{\"command\":\"mvn test -pl core\"}"),
                new CommandResult("[INFO] Running ReminderTest\n[ERROR] ReminderTest.firesOnce expected:<2> but was:<1>\n",
                        "", 1, 10, false).toString(),
                false);
        ledgers.record(CONVERSATION, call("runCommand", "{\"command\":\"gh pr create --title Fix\"}"),
                new CommandResult("https://github.com/acme/app/pull/42\n", "", 0, 10, false).toString(), false);

        TaskLedger.Snapshot ledger = ledgers.snapshot(CONVERSATION).orElseThrow();

        assertEquals(List.of(new TaskLedger.FileRead("src/Reminder.java", TaskLedger.hash("class Reminder {}"), 1)),
                ledger.filesRead());
        assertEquals(List.of(new TaskLedger.FileEdit("src/Reminder.java", 2)), ledger.filesEdited());
        assertEquals(2, ledger.commands().size());
        TaskLedger.Command build = ledger.commands().getFirst();
        assertEquals("mvn test -pl core", build.line());
        assertEquals(1, build.exitCode());
        assertEquals("[ERROR] ReminderTest.firesOnce expected:<2> but was:<1>", build.failingLine());
        TaskLedger.Verification verification = ledger.lastVerification().orElseThrow();
        assertFalse(verification.passed());
        assertEquals("mvn", verification.kind());
        assertEquals(3, verification.step());
        assertEquals(List.of(), ledger.created());
    }

    @Test
    void aCallThatWasHeldOrPlannedIsNotRecordedAsDone() {
        ledgers.record(CONVERSATION, call("readFile", "{\"path\":\"a.txt\"}"), "a", false);
        ledgers.record(CONVERSATION, call("editFile", "{\"path\":\"a.txt\"}"),
                "Not run: plan mode is on. Recorded as step 1 (editFile) in the pending plan.", false);
        ledgers.record(CONVERSATION, call("runCommand", "{\"command\":\"mvn test\"}"),
                "Not run: the tool runCommand needs owner approval.", false);

        TaskLedger.Snapshot ledger = ledgers.snapshot(CONVERSATION).orElseThrow();

        assertEquals(List.of(), ledger.filesEdited());
        assertEquals(List.of(), ledger.commands());
        assertTrue(ledger.lastVerification().isEmpty());
    }

    @Test
    void onlyAPassingRunOfTheSameKindClearsTheFailure() {
        ledgers.record(CONVERSATION, call("runCommand", "{\"command\":\"cd core && mvn verify\"}"),
                new CommandResult("BUILD FAILURE\n", "", 1, 10, false).toString(), false);
        ledgers.record(CONVERSATION, call("runCommand", "{\"command\":\"npm test\"}"),
                new CommandResult("ok\n", "", 0, 10, false).toString(), false);

        assertFalse(ledgers.snapshot(CONVERSATION).orElseThrow().lastVerification().orElseThrow().passed());

        ledgers.record(CONVERSATION, call("runCommand", "{\"command\":\"mvn verify\"}"),
                new CommandResult("BUILD SUCCESS\n", "", 0, 10, false).toString(), false);

        TaskLedger.Verification verification = ledgers.snapshot(CONVERSATION).orElseThrow().lastVerification()
                .orElseThrow();
        assertTrue(verification.passed());
        assertEquals(3, verification.step());
    }

    @Test
    void theRenderedBlockNamesTheRequestAndTheRedVerification() {
        ledgers.record(CONVERSATION, call("runCommand", "{\"command\":\"mvn test\"}"),
                new CommandResult("[ERROR] ReminderTest.firesOnce expected:<2> but was:<1>\n", "", 1, 10, false)
                        .toString(),
                false);
        List<ChatMessage> history = List.of(UserMessage.from("Fix ReminderTest.firesOnce"),
                AiMessage.from("On it."));

        String block = ledgers.render(CONVERSATION, history).orElseThrow();

        assertTrue(block.startsWith("<task-ledger>"), block);
        assertTrue(block.endsWith("</task-ledger>"), block);
        assertTrue(block.contains("Fix ReminderTest.firesOnce"), block);
        assertTrue(block.contains("expected:<2> but was:<1>"), block);
        assertTrue(block.contains("failed"), block);
    }

    @Test
    void aModelMessageAloneOrAToolOfNoKindChangesNothing() {
        List<ChatMessage> history = List.of(UserMessage.from("Fix the build"),
                AiMessage.from("I ran mvn test and it failed with expected:<2> but was:<1>"));

        assertTrue(ledgers.render(CONVERSATION, history).isEmpty());

        ledgers.record(CONVERSATION, call("searchMemories", "{\"query\":\"build\"}"), "nothing", false);

        assertTrue(ledgers.snapshot(CONVERSATION).isEmpty());
        assertTrue(ledgers.render(CONVERSATION, history).isEmpty());
    }

    @Test
    void clearingTheConversationDropsItsLedger() {
        ledgers.record(CONVERSATION, call("readFile", "{\"path\":\"a\"}"), "x", false);

        ledgers.clear(CONVERSATION);

        assertTrue(ledgers.snapshot(CONVERSATION).isEmpty());
    }

    static ToolExecutionRequest call(String name, String arguments) {
        return ToolExecutionRequest.builder().id("call-" + name).name(name).arguments(arguments).build();
    }
}
