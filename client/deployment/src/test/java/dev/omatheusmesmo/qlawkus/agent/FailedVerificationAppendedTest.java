package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.agent.ledger.VerificationNotice;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.SoulEngine;
import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;

class FailedVerificationAppendedTest {

    private static final String CONVERSATION = "qlawkus-runner-red";

    private final TaskLedgers ledgers = new TaskLedgers(TaskLedgers.Settings.defaults(),
            TestRedactors.withNoConfiguredSecrets());

    @Test
    void aTurnThatEndsOverARedBuildReturnsTheReplyPlusTheFailureLine() {
        ledgers.record(CONVERSATION, call("runCommand", "{\"command\":\"mvn test\"}"),
                new CommandResult("[ERROR] ReminderTest.firesOnce expected:<2> but was:<1>\n", "", 1, 10, false)
                        .toString(),
                false);

        assertEquals("All done, the task is complete.\n\nLast verification still failing: mvn: "
                + "[ERROR] ReminderTest.firesOnce expected:<2> but was:<1>.",
                runner("All done, the task is complete.").chat(CONVERSATION, "finish the task"));
    }

    @Test
    void aTurnOverAGreenBuildReturnsTheReplyUnchanged() {
        ledgers.record(CONVERSATION, call("runCommand", "{\"command\":\"mvn test\"}"),
                new CommandResult("BUILD SUCCESS\n", "", 0, 10, false).toString(), false);

        assertEquals("All done.", runner("All done.").chat(CONVERSATION, "finish the task"));
    }

    @Test
    void aTurnThatRanNoVerificationReturnsTheReplyUnchanged() {
        assertEquals("All done.", runner("All done.").chat(CONVERSATION, "finish the task"));
    }

    private static ToolExecutionRequest call(String name, String arguments) {
        return ToolExecutionRequest.builder().name(name).arguments(arguments).build();
    }

    private AgentRunner runner(String reply) {
        QlawkusAgent agent = mock(QlawkusAgent.class);
        when(agent.chat(anyString(), anyString(), anyString())).thenReturn(reply);
        SoulEngine soul = mock(SoulEngine.class);
        when(soul.getSystemMessage(anyString())).thenReturn(Optional.empty());
        AgentRunner runner = new AgentRunner();
        runner.lifecycle = mock(ConversationLifecycle.class);
        runner.ledgers = ledgers;
        runner.notice = new VerificationNotice(ledgers, true);
        runner.agent = agent;
        runner.soulEngine = soul;
        runner.delivery = mock(AgentDeliveryContext.class);
        runner.redactor = mock(SecretRedactor.class);
        runner.languages = new ReplyLanguageResolver(new PromptReplyLanguageDecision());
        return runner;
    }
}
