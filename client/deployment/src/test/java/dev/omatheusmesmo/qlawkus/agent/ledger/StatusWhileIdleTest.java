package dev.omatheusmesmo.qlawkus.agent.ledger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;

class StatusWhileIdleTest {

    private static final String CONVERSATION = "owner-idle";

    private final TaskLedgers ledgers = new TaskLedgers(TaskLedgers.Settings.defaults(),
            TestRedactors.withNoConfiguredSecrets());
    private final TaskStatusService statusService = new TaskStatusService(List.of("what are you doing"), ledgers);

    @Test
    void whenNothingIsRunningAndNoHistoryExistsItReportsIdleOnly() {
        String reply = statusService.tryAnswer(CONVERSATION, "/status").orElseThrow();

        assertTrue(reply.startsWith("Nothing is running right now."), reply);
        assertFalse(reply.contains("Last request:"), reply);
    }

    @Test
    void afterATurnFinishesIdleStatusShowsTheLastTasksOutcomeAndVerification() {
        ledgers.turnStarted(CONVERSATION, "Fix ReminderServiceTest.firesOnce");
        ledgers.record(CONVERSATION,
                ToolExecutionRequest.builder().id("1").name("editFile")
                        .arguments("{\"path\":\"src/Reminder.java\"}").build(),
                "edited", false);
        ledgers.record(CONVERSATION,
                ToolExecutionRequest.builder().id("2").name("runCommand")
                        .arguments("{\"command\":\"mvn test\"}").build(),
                new CommandResult("[ERROR] expected:<2> but was:<1>\n", "", 1, 10, false).toString(), false);
        ledgers.turnFinished(CONVERSATION, "ok");

        String reply = statusService.tryAnswer(CONVERSATION, "/status").orElseThrow();

        assertTrue(reply.startsWith("Nothing is running right now."), reply);
        assertTrue(reply.contains("Last request: Fix ReminderServiceTest.firesOnce"), reply);
        assertTrue(reply.contains("Last outcome: completed"), reply);
        assertTrue(reply.contains("expected:<2> but was:<1>"), reply);
        assertTrue(reply.contains("src/Reminder.java"), reply);
    }
}
