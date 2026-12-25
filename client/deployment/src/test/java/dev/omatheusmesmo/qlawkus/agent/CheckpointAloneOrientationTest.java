package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/**
 * The checkpoint-alone row of the long-task table (#1030, #1032): without injecting the live {@code <task-ledger>}
 * block, periodic checkpoints keep the objective, blocker and files in the compaction anchor across all compactions
 * of a 45 round turn.
 */
@QuarkusTest
@TestProfile(CheckpointAloneProfile.class)
@ConnectWireMock
class CheckpointAloneOrientationTest {

    WireMock wiremock;

    @Inject
    AgentRunner runner;

    @Inject
    LongTurnCompactionFixtureTest.Compactions compactions;

    @Inject
    @QlawTool
    LongTaskTools tools;

    @Test
    void checkpointAlonePreservesTaskAndRedReasonAcrossCompactions() {
        LongTaskScenario.Outcome outcome = new LongTaskScenario(wiremock, runner, compactions, tools)
                .play(LongTaskScenario.Strategy.CHECKPOINT);

        System.out.println(outcome.row());
        assertTrue(outcome.compactions() > 0, outcome.row());
        assertTrue(outcome.lastCall().namesTheTask(), outcome.row());
        assertTrue(outcome.lastCall().namesTheRedReason(), outcome.row());
        assertFalse(outcome.lastCall().contains("<task-ledger>"), outcome.row());
        assertTrue(outcome.lastCall().contains("## Blocked by"), outcome.row());
    }
}
