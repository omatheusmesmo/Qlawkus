package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.testing.LongTurnFixture;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/**
 * The task ledger row of the long-task table (#1030, #1031): the ledger is written from the tool events, so the call
 * that follows the last round of a 45 round task names the task and why the build is red after every compaction,
 * and each round's request carries the ledger as the round before it left it.
 */
@QuarkusTest
@TestProfile(TaskLedgerProfile.class)
@ConnectWireMock
class TaskLedgerReachesEveryRoundTest {

    WireMock wiremock;

    @Inject
    AgentRunner runner;

    @Inject
    LongTurnCompactionFixtureTest.Compactions compactions;

    @Inject
    @QlawTool
    LongTaskTools tools;

    @Test
    void theLastCallOfAFortyFiveRoundTaskNamesTheTaskAndWhyTheBuildIsRedAndEveryRoundSeesTheRoundBefore() {
        LongTaskScenario.Outcome outcome = new LongTaskScenario(wiremock, runner, compactions, tools)
                .play(LongTaskScenario.Strategy.TASK_LEDGER);

        System.out.printf("%s cacheable=%.2f%n", outcome.row(), outcome.cacheableShare());
        assertTrue(outcome.cacheableShare() > 0.7, "only " + outcome.cacheableShare() + " of the turn is cacheable");
        assertTrue(outcome.compactions() > 0, outcome.row());
        assertTrue(outcome.lastCall().namesTheTask(), outcome.row());
        assertTrue(outcome.lastCall().namesTheRedReason(), outcome.row());

        String roundTwentyNine = "ReminderStore (sha256 ";
        LongTaskScenario.Request round29 = outcome.callOfRound(29);
        LongTaskScenario.Request round30 = outcome.callOfRound(30);
        assertTrue(round30.contains("<task-ledger>"), round30.toString());
        assertTrue(round30.contains("step 29)"), round30.toString());
        assertTrue(round30.contains(roundTwentyNine), round30.toString());
        assertFalse(round29.contains("step 29)"), round29.toString());
        assertTrue(outcome.callOfRound(LongTurnFixture.RED_ROUND + 1).contains(LongTurnFixture.RED_REASON));
    }
}
