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
 * The baseline row of the long-task table (#1030): on today's code the last request of a 45 round task still names
 * the task, which the first user message anchors, and no longer names why the build is red. It asserts that failing
 * outcome on purpose: the day a strategy keeps the reason, this test flips and has to be changed with it, and its
 * row moves to the strategy's own test.
 */
@QuarkusTest
@TestProfile(LongTurnCompactionFixtureTest.Profiles.class)
@ConnectWireMock
class LongTaskOrientationBaselineTest {

    WireMock wiremock;

    @Inject
    AgentRunner runner;

    @Inject
    LongTurnCompactionFixtureTest.Compactions compactions;

    @Inject
    @QlawTool
    LongTaskTools tools;

    @Test
    void afterTheCompactionsOfAFortyFiveRoundTaskTheLastCallNamesTheTaskAndNotWhyTheBuildIsRed() {
        LongTaskScenario.Outcome outcome = new LongTaskScenario(wiremock, runner, compactions, tools)
                .play(LongTaskScenario.Strategy.BASELINE);

        System.out.println(outcome.row());
        assertTrue(outcome.compactions() > 0, outcome.row());
        assertTrue(outcome.lastCall().namesTheTask(), outcome.row());
        assertFalse(outcome.lastCall().namesTheRedReason(), outcome.row());
    }
}
