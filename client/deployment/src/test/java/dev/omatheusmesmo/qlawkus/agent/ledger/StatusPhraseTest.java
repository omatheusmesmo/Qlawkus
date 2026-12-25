package dev.omatheusmesmo.qlawkus.agent.ledger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;

class StatusPhraseTest {

    private static final String CONVERSATION = "phrase-test";

    private final TaskLedgers ledgers = new TaskLedgers(TaskLedgers.Settings.defaults(),
            TestRedactors.withNoConfiguredSecrets());
    private final TaskStatusService statusService = new TaskStatusService(
            List.of("what are you doing", "o que você está fazendo"), ledgers);

    @Test
    void configuredPhrasesMatchOnlyWhileATurnIsRunning() {
        assertTrue(statusService.tryAnswer(CONVERSATION, "What are you doing?").isEmpty());
        assertTrue(statusService.tryAnswer(CONVERSATION, "  o que você está fazendo?! ").isEmpty());
        assertTrue(statusService.tryAnswer(CONVERSATION, "/btw check something else").isEmpty());
        assertTrue(statusService.tryAnswer(CONVERSATION, "/status@qlawkus_bot").isPresent());
        assertTrue(statusService.tryAnswer(CONVERSATION, "/btw").isPresent());

        AgentTurn turn = AgentTurn.open(CONVERSATION, "discord", false).request("Run the full build");
        try {
            String reply = statusService.tryAnswer(CONVERSATION, "What are you doing?").orElseThrow();
            assertTrue(reply.startsWith("Running ("), reply);
            assertTrue(reply.contains("Run the full build"), reply);
            assertTrue(statusService.tryAnswer(CONVERSATION, "  o que você está fazendo?! ").isPresent());
            assertTrue(statusService.tryAnswer(CONVERSATION, "Please fix the tests").isEmpty());
            assertTrue(statusService.tryAnswer("other-conversation", "What are you doing?").isEmpty());
        } finally {
            turn.close("ok");
        }

        assertFalse(statusService.tryAnswer(CONVERSATION, "What are you doing?").isPresent());
    }
}
