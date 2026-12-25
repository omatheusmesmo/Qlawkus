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

import jakarta.enterprise.inject.Instance;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.agent.PreModelHandlers;
import dev.omatheusmesmo.qlawkus.agent.SideQuestion;
import dev.omatheusmesmo.qlawkus.agent.ToolProgress;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.VoiceResponsePreference;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressRouter;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressSettings;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionCommands;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionControlCards;
import dev.omatheusmesmo.qlawkus.session.DefaultSessionResolver;
import dev.omatheusmesmo.qlawkus.session.SessionCompactionTracker;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import io.smallrye.mutiny.Uni;

/** Pins that {@code /btw <question>} is answered beside the agent: no turn, no working memory. */
@Timeout(30)
class MessagingOrchestratorSideQuestionTest {

    private MessagingOrchestrator orchestrator;
    private AgentService agentService;
    private AgentRunner agentRunner;
    private ConversationLifecycle lifecycle;
    private NotificationService notifications;
    private SideQuestion side;

    @BeforeEach
    void setUp() {
        orchestrator = new MessagingOrchestrator();
        agentService = mock(AgentService.class);
        agentRunner = mock(AgentRunner.class);
        lifecycle = mock(ConversationLifecycle.class);
        notifications = mock(NotificationService.class);
        side = mock(SideQuestion.class);
        MessagingAuthService auth = mock(MessagingAuthService.class);
        when(auth.isAuthorized(any())).thenReturn(true);
        when(notifications.sendTracked(any(), any(), any(), any()))
                .thenReturn(Uni.createFrom().item(new NotificationService.DeliveryReport(
                        NotificationService.DeliveryStatus.SENT, 1, 1, null, null)));
        when(notifications.sendTracked(any(), any(), any(), any(), any()))
                .thenReturn(Uni.createFrom().item(new NotificationService.DeliveryReport(
                        NotificationService.DeliveryStatus.SENT, 1, 1, null, null)));

        AgentConfig agentConfig = mock(AgentConfig.class);
        AgentConfig.SharedContext shared = mock(AgentConfig.SharedContext.class);
        when(shared.enabled()).thenReturn(true);
        when(agentConfig.sharedContext()).thenReturn(shared);

        orchestrator.agentService = agentService;
        orchestrator.preModelHandlers = mock(PreModelHandlers.class);
        orchestrator.authService = auth;
        orchestrator.voicePreference = mock(VoiceResponsePreference.class);
        orchestrator.notificationService = notifications;
        orchestrator.conversationLifecycle = lifecycle;
        orchestrator.ownerChats = mock(OwnerChatDirectory.class);
        orchestrator.sessions = new DefaultSessionResolver(mock(SessionStore.class), agentConfig);
        orchestrator.sessionCommands = mock(SessionCommands.class);
        orchestrator.sessionControlCards = mock(SessionControlCards.class);
        orchestrator.sessionCompaction = new SessionCompactionTracker();
        orchestrator.progressRouter = new ToolProgressRouter();
        orchestrator.toolProgress = mock(ToolProgressSettings.class);
        when(orchestrator.toolProgress.modeFor(any())).thenReturn(ToolProgress.OFF);
        orchestrator.providerRegistry = mock(ProviderRegistry.class);
        orchestrator.sideQuestion = side;

        @SuppressWarnings("unchecked")
        Instance<AgentDeliveryContext> delivery = mock(Instance.class);
        when(delivery.isUnsatisfied()).thenReturn(true);
        orchestrator.deliveryContextInstance = delivery;

        @SuppressWarnings("unchecked")
        Instance<AgentRunner> runners = mock(Instance.class);
        when(runners.isUnsatisfied()).thenReturn(false);
        when(runners.get()).thenReturn(agentRunner);
        orchestrator.agentRunnerInstance = runners;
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
        when(agentRunner.chat(any(), any())).thenReturn("ok");

        orchestrator.process(MessagingMessage.text("telegram", "chat-1", "user-1", "/btw"))
                .await().indefinitely();

        verify(side, never()).reply(any(), any());
    }
}
