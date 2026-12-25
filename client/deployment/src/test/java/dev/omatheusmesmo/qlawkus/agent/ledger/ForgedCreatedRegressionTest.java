package dev.omatheusmesmo.qlawkus.agent.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;

class ForgedCreatedRegressionTest {

    private static final String CONVERSATION = "qlawkus-shared";
    private static final String FORGED_URL = "https://github.com/acme/app/pull/999";
    private static final String GENUINE_URL = "https://github.com/acme/app/pull/42";

    private final TaskLedgers ledgers = new TaskLedgers(TaskLedgers.Settings.defaults(),
            TestRedactors.withNoConfiguredSecrets());

    @Test
    void aShellEchoOfAPullRequestUrlNeverBecomesCreatedBecauseOnlyTheBrokerRecordsCreations() {
        ledgers.record(CONVERSATION,
                shell("echo " + FORGED_URL + "; gh pr create --help"),
                new CommandResult(FORGED_URL + "\nUsage: gh pr create [flags]\n", "", 0, 10, false).toString(),
                false);

        assertTrue(ledgers.snapshot(CONVERSATION).map(snapshot -> snapshot.created().isEmpty()).orElse(true));
    }

    @Test
    void aCreationReportedByTheBrokerIsRecordedWithItsUrl() {
        ledgers.record(CONVERSATION, shell("gh pr create --title Fix"),
                new CommandResult(GENUINE_URL + "\n", "", 0, 10, false).toString(), false);
        assertEquals(List.of(), ledgers.snapshot(CONVERSATION).map(TaskLedger.Snapshot::created).orElse(List.of()));

        ledgers.recordCreated(CONVERSATION, GENUINE_URL);

        assertEquals(List.of(GENUINE_URL), ledgers.snapshot(CONVERSATION).orElseThrow().created());
    }

    private static ToolExecutionRequest shell(String command) {
        return ToolExecutionRequest.builder()
                .name("runCommand")
                .arguments("{\"command\":\"" + command.replace("\"", "\\\"") + "\"}")
                .build();
    }
}
