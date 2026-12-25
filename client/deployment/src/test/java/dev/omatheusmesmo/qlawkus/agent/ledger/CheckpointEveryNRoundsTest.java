package dev.omatheusmesmo.qlawkus.agent.ledger;

import static dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgerRecordsToolEventsTest.call;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;

class CheckpointEveryNRoundsTest {

    private static final String CONVERSATION = "owner-checkpoint-n";

    @Test
    void sixtyToolRoundsProduceCheckpointsAtRoundsTwentyFiveAndFifty() {
        TaskLedgers.Settings settings = new TaskLedgers.Settings(
                true,
                List.of("readFile"),
                List.of("writeFile", "editFile", "deleteFile"),
                List.of("runCommand"),
                List.of("mvn"),
                8,
                200,
                1600,
                256,
                25);
        TaskLedgers ledgers = new TaskLedgers(settings, TestRedactors.withNoConfiguredSecrets());

        runSixtyRounds(ledgers);

        assertEquals(List.of(25, 50), ledgers.checkpointRounds(CONVERSATION));
        TaskCheckpoint latest = ledgers.latestCheckpoint(CONVERSATION).orElseThrow();
        assertEquals(50, latest.round());
        assertTrue(latest.done().contains("src/File-50.java"), latest.done());
        assertTrue(latest.files().contains("src/File-50.java"), latest.files());
    }

    @Test
    void zeroDisablesPeriodicCheckpoints() {
        TaskLedgers.Settings settings = new TaskLedgers.Settings(
                true,
                List.of("readFile"),
                List.of("writeFile", "editFile", "deleteFile"),
                List.of("runCommand"),
                List.of("mvn"),
                8,
                200,
                1600,
                256,
                0);
        TaskLedgers ledgers = new TaskLedgers(settings, TestRedactors.withNoConfiguredSecrets());

        runSixtyRounds(ledgers);

        assertTrue(ledgers.checkpointRounds(CONVERSATION).isEmpty());
        assertTrue(ledgers.latestCheckpoint(CONVERSATION).isEmpty());
    }

    private static void runSixtyRounds(TaskLedgers ledgers) {
        for (int round = 1; round <= 60; round++) {
            if (round % 10 == 0) {
                ledgers.record(
                        CONVERSATION,
                        call("editFile", "{\"path\":\"src/File-" + round + ".java\"}"),
                        "edited",
                        false);
            } else if (round == 35) {
                ledgers.record(
                        CONVERSATION,
                        call("runCommand", "{\"command\":\"mvn test\"}"),
                        new CommandResult("BUILD SUCCESS\n", "", 0, 10, false).toString(),
                        false);
            } else {
                ledgers.record(
                        CONVERSATION,
                        call("readFile", "{\"path\":\"src/Read-" + round + ".java\"}"),
                        "class Read" + round + " {}",
                        false);
            }
        }
    }
}
