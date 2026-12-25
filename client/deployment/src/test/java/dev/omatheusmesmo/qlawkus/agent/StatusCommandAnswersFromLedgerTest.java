package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicReference;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.agent.ledger.TaskStatusService;
import dev.omatheusmesmo.qlawkus.testing.LongTurnFixture;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/**
 * Verifies #1033 against the 45-round scenario (#1030): while the long turn is still running after
 * multiple compactions, both {@code /status} and a natural-language status question answer from the
 * task ledger with the task and the red verification reason without making any model call.
 */
@QuarkusTest
@TestProfile(TaskLedgerProfile.class)
@ConnectWireMock
class StatusCommandAnswersFromLedgerTest {

    WireMock wiremock;

    @Inject
    AgentRunner runner;

    @Inject
    LongTurnCompactionFixtureTest.Compactions compactions;

    @Inject
    @QlawTool
    LongTaskTools tools;

    @Inject
    TaskStatusService statusService;

    @Test
    void statusAndLivePhraseAnswerMidTurnFromLedgerWithoutCallingTheModel() {
        AtomicReference<String> commandReply = new AtomicReference<>();
        AtomicReference<String> phraseReply = new AtomicReference<>();
        AtomicReference<Integer> requestsBefore = new AtomicReference<>();
        AtomicReference<Integer> requestsAfter = new AtomicReference<>();

        LongTaskScenario.Outcome outcome = new LongTaskScenario(wiremock, runner, compactions, tools)
                .play(LongTaskScenario.Strategy.TASK_LEDGER, conversation -> {
                    requestsBefore.set(wiremock.find(WireMock.anyRequestedFor(WireMock.anyUrl())).size());
                    commandReply.set(statusService.tryAnswer(conversation, "/status").orElseThrow());
                    phraseReply.set(statusService.tryAnswer(conversation, "What are you doing?").orElseThrow());
                    requestsAfter.set(wiremock.find(WireMock.anyRequestedFor(WireMock.anyUrl())).size());
                });

        assertTrue(outcome.compactions() > 0, outcome.row());
        assertEquals(requestsBefore.get(), requestsAfter.get(), "status must not call the model");
        for (String reply : new String[] { commandReply.get(), phraseReply.get() }) {
            assertTrue(reply.startsWith("Running ("), reply);
            assertTrue(reply.contains(LongTurnFixture.TASK), reply);
            assertTrue(reply.contains(LongTurnFixture.RED_REASON), reply);
            assertTrue(reply.contains("failed at step " + LongTurnFixture.RED_ROUND), reply);
        }
    }
}
