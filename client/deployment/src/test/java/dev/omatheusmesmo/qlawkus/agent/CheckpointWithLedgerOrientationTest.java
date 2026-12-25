package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/**
 * The combined task-ledger + checkpoint row of the long-task table (#1030, #1031, #1032).
 */
@QuarkusTest
@TestProfile(CheckpointWithLedgerProfile.class)
@ConnectWireMock
class CheckpointWithLedgerOrientationTest {

    WireMock wiremock;

    @Inject
    AgentRunner runner;

    @Inject
    LongTurnCompactionFixtureTest.Compactions compactions;

    @Inject
    @QlawTool
    LongTaskTools tools;

    @Test
    void checkpointWithTaskLedgerPreservesTaskBlockerAndLedgerSectionsAcrossCompactions() {
        LongTaskScenario.Outcome outcome = new LongTaskScenario(wiremock, runner, compactions, tools)
                .play(LongTaskScenario.Strategy.CHECKPOINT_AND_LEDGER);

        System.out.println(outcome.row());
        assertTrue(outcome.compactions() > 0, outcome.row());
        assertTrue(outcome.lastCall().namesTheTask(), outcome.row());
        assertTrue(outcome.lastCall().namesTheRedReason(), outcome.row());
        assertTrue(outcome.lastCall().contains("<task-ledger>"), outcome.row());
        assertTrue(outcome.lastCall().contains("## Blocked by"), outcome.row());
    }
}
