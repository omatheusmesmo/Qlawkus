package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.agent.SideQuestion;
import dev.omatheusmesmo.qlawkus.agent.TurnReply;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;

/** Pins that {@code /btw <question>} is answered beside the agent: no turn, no working memory. */
@Timeout(30)
class MessagingOrchestratorSideQuestionTest {

    private OrchestratorFixture orchestrator;
    private AgentService agentService;
    private AgentRunner agentRunner;
    private ConversationLifecycle lifecycle;
    private NotificationService notifications;
    private SideQuestion side;

    @BeforeEach
    void setUp() {
        orchestrator = new OrchestratorFixture();
        agentService = orchestrator.agentService;
        agentRunner = mock(AgentRunner.class);
        lifecycle = orchestrator.conversationLifecycle;
        notifications = orchestrator.notificationService;
        side = orchestrator.sideQuestion;
        orchestrator.agentRunnerInstance = OrchestratorFixture.instanceOf(agentRunner);
    }

    @Test
    void aSideQuestionIsAnsweredWithoutStartingATurn() {
        when(side.reply(any(), eq("/btw what is 2+2?"))).thenReturn("Four.");

        orchestrator.process(MessagingMessage.text("telegram", "chat-1", "user-1", "/btw what is 2+2?"))
                .await().indefinitely();

        verify(notifications).sendTracked(eq("telegram"), eq("chat-1"), eq("Four."), any());
        verifyNoInteractions(agentService, agentRunner, lifecycle);
    }

    @Test
    void aSideQuestionIsAnsweredWhileATurnHoldsTheConversation() {
        when(side.reply(any(), eq("/btw and now?"))).thenReturn("Now it is four.");
        ConversationTurnGate.Permit held = orchestrator.gate.acquire(ConversationId.SHARED).await().indefinitely();

        assertTrue(orchestrator.gate.busy(ConversationId.SHARED));

        orchestrator.process(MessagingMessage.text("telegram", "chat-1", "user-1", "/btw and now?"))
                .await().atMost(Duration.ofSeconds(5));

        verify(notifications).sendTracked(eq("telegram"), eq("chat-1"), eq("Now it is four."), any());
        held.release();
    }

    @Test
    void aBareCommandIsNotASideQuestion() {
        when(agentRunner.reply(any(), any())).thenReturn(TurnReply.notice("ok"));

        orchestrator.process(MessagingMessage.text("telegram", "chat-1", "user-1", "/btw"))
                .await().indefinitely();

        verify(side, never()).reply(any(), any());
    }
}
