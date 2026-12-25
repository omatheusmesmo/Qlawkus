package dev.omatheusmesmo.qlawkus.agent.ledger;

import static dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgerRecordsToolEventsTest.call;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;

class VerificationNoticeTest {

    private static final String CONVERSATION = "owner";
    private static final String TOKEN = "ghp_" + "a1B2c3D4e5".repeat(4);

    private final TaskLedgers ledgers = new TaskLedgers(TaskLedgers.Settings.defaults(),
            TestRedactors.withNoConfiguredSecrets());
    private final VerificationNotice notice = new VerificationNotice(ledgers, true);

    @Test
    void aRedVerificationIsAppendedAfterTheModelReply() {
        run("mvn test", "[ERROR] ReminderTest.firesOnce expected:<2> but was:<1>", 1);

        assertEquals("all done\n\nLast verification still failing: mvn: "
                + "[ERROR] ReminderTest.firesOnce expected:<2> but was:<1>.",
                notice.append(CONVERSATION, "all done"));
    }

    @Test
    void aPassingRunOfTheSameKindClearsTheLine() {
        run("mvn test", "BUILD FAILURE", 1);
        run("mvn verify", "BUILD SUCCESS", 0);

        assertEquals(Optional.empty(), notice.line(CONVERSATION));
        assertEquals("all done", notice.append(CONVERSATION, "all done"));
    }

    @Test
    void aConversationThatRanNoVerificationGetsNoLine() {
        ledgers.record(CONVERSATION, call("readFile", "{\"path\":\"src/Reminder.java\"}"), "class Reminder {}", false);

        assertEquals(Optional.empty(), notice.line(CONVERSATION));
        assertEquals("all done", notice.append(CONVERSATION, "all done"));
    }

    @Test
    void aPassingCommandOfAnotherKindLeavesTheRedState() {
        run("mvn test", "BUILD FAILURE", 1);
        run("npm test", "ok", 0);

        assertTrue(notice.line(CONVERSATION).orElseThrow().startsWith("Last verification still failing: mvn"));
    }

    @Test
    void theFailingLineIsRedactedLikeAnyCommandOutput() {
        run("mvn deploy", "[ERROR] 401 for token " + TOKEN, 1);

        String line = notice.line(CONVERSATION).orElseThrow();

        assertFalse(line.contains(TOKEN), line);
        assertTrue(line.contains("[redacted]"), line);
    }

    @Test
    void theSettingTurnsTheLineOff() {
        run("mvn test", "BUILD FAILURE", 1);

        VerificationNotice off = new VerificationNotice(ledgers, false);

        assertEquals("all done", off.append(CONVERSATION, "all done"));
    }

    @Test
    void theModelInputTellsItNotToReportCompletionWhileTheVerificationFails() {
        run("mvn test", "BUILD FAILURE", 1);

        String block = ledgers.render(CONVERSATION, List.of()).orElseThrow();

        assertTrue(block.contains("Do not report the task as complete while the last verification is failed"), block);
    }

    private void run(String command, String output, int exit) {
        ledgers.record(CONVERSATION, call("runCommand", "{\"command\":\"" + command + "\"}"),
                new CommandResult(output + "\n", "", exit, 10, false).toString(), false);
    }
}
