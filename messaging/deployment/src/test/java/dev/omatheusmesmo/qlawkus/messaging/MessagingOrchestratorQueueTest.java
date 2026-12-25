package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import jakarta.enterprise.inject.Instance;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.PreModelHandlers;
import dev.omatheusmesmo.qlawkus.agent.ToolProgress;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.VoiceResponsePreference;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalCommands;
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

/**
 * Pins that a message sent while the agent is still answering waits for that turn, in order, with the owner
 * told it is queued, and that a command which never reaches the model is not held behind the turn.
 */
@Timeout(30)
class MessagingOrchestratorQueueTest {

    private MessagingOrchestrator orchestrator;
    private AgentRunner agentRunner;
    private NotificationService notifications;
    private ApprovalCommands approvals;
    private final CountDownLatch firstTurnRunning = new CountDownLatch(1);
    private final CountDownLatch finishFirstTurn = new CountDownLatch(1);
    private final List<String> asked = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        orchestrator = new MessagingOrchestrator();
        agentRunner = mock(AgentRunner.class);
        notifications = mock(NotificationService.class);
        approvals = mock(ApprovalCommands.class);
        MessagingAuthService auth = mock(MessagingAuthService.class);
        when(auth.isAuthorized(any())).thenReturn(true);
        when(notifications.send(any(), any(), any(), any())).thenReturn(Uni.createFrom().voidItem());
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

        orchestrator.agentService = mock(AgentService.class);
        orchestrator.preModelHandlers = mock(PreModelHandlers.class);
        orchestrator.authService = auth;
        orchestrator.voicePreference = mock(VoiceResponsePreference.class);
        orchestrator.notificationService = notifications;
        orchestrator.conversationLifecycle = mock(ConversationLifecycle.class);
        orchestrator.ownerChats = mock(OwnerChatDirectory.class);
        orchestrator.sessions = new DefaultSessionResolver(mock(SessionStore.class), agentConfig);
        orchestrator.sessionCommands = mock(SessionCommands.class);
        orchestrator.sessionControlCards = mock(SessionControlCards.class);
        orchestrator.sessionCompaction = new SessionCompactionTracker();
        orchestrator.progressRouter = new ToolProgressRouter();
        orchestrator.toolProgress = mock(ToolProgressSettings.class);
        when(orchestrator.toolProgress.modeFor(any())).thenReturn(ToolProgress.OFF);
        orchestrator.providerRegistry = mock(ProviderRegistry.class);
        orchestrator.approvalCommands = approvals;
        when(approvals.handle(any(), any())).thenReturn("Approved.");

        @SuppressWarnings("unchecked")
        Instance<AgentDeliveryContext> delivery = mock(Instance.class);
        when(delivery.isUnsatisfied()).thenReturn(true);
        orchestrator.deliveryContextInstance = delivery;

        @SuppressWarnings("unchecked")
        Instance<AgentRunner> runners = mock(Instance.class);
        when(runners.isUnsatisfied()).thenReturn(false);
        when(runners.get()).thenReturn(agentRunner);
        orchestrator.agentRunnerInstance = runners;

        when(agentRunner.chat(any(), any())).thenAnswer(call -> {
            String text = call.getArgument(1);
            asked.add(text);
            if (text.equals("first")) {
                firstTurnRunning.countDown();
                finishFirstTurn.await();
            }
            return "answer to " + text;
        });
    }

    @Test
    void aSecondMessageWaitsForTheRunningTurnAndTheOwnerIsToldItIsQueued() throws Exception {
        CompletableFuture<Void> first = start("first");
        assertTrue(firstTurnRunning.await(5, TimeUnit.SECONDS));

        CompletableFuture<Void> second = start("second");
        Thread.sleep(300);

        assertEquals(List.of("first"), asked, "the second message must not reach the agent while the first runs");
        assertFalse(second.isDone());
        verify(notifications, times(1)).send(eq("telegram"), eq("chat-1"),
                eq(MessagingOrchestrator.QUEUED_NOTICE), any());

        finishFirstTurn.countDown();
        first.get(5, TimeUnit.SECONDS);
        second.get(5, TimeUnit.SECONDS);

        assertEquals(List.of("first", "second"), asked);
        verify(notifications).sendTracked(eq("telegram"), eq("chat-1"), eq("answer to first"), any());
        verify(notifications).sendTracked(eq("telegram"), eq("chat-1"), eq("answer to second"), any());
    }

    @Test
    void aMessageThatFindsTheConversationIdleIsNotToldItIsQueued() throws Exception {
        finishFirstTurn.countDown();

        start("first").get(5, TimeUnit.SECONDS);

        verify(notifications, never()).send(any(), any(), eq(MessagingOrchestrator.QUEUED_NOTICE), any());
    }

    @Test
    void anApprovalIsAnsweredWhileATurnIsStillRunning() throws Exception {
        CompletableFuture<Void> first = start("first");
        assertTrue(firstTurnRunning.await(5, TimeUnit.SECONDS));

        start("/approve 7f3a").get(5, TimeUnit.SECONDS);

        verify(notifications).sendTracked(eq("telegram"), eq("chat-1"), eq("Approved."), any());
        assertFalse(first.isDone(), "the approval was answered while the turn was still running");
        finishFirstTurn.countDown();
        first.get(5, TimeUnit.SECONDS);
    }

    @Test
    void theNextMessageRunsEvenWhenTheTurnAheadOfItFailed() throws Exception {
        doAnswer(call -> {
            asked.add("first");
            firstTurnRunning.countDown();
            finishFirstTurn.await();
            throw new IllegalStateException("model unavailable");
        }).when(agentRunner).chat(any(), eq("first"));
        CompletableFuture<Void> first = start("first");
        assertTrue(firstTurnRunning.await(5, TimeUnit.SECONDS));
        CompletableFuture<Void> second = start("second");

        finishFirstTurn.countDown();
        first.get(5, TimeUnit.SECONDS);
        second.get(5, TimeUnit.SECONDS);

        assertEquals(List.of("first", "second"), asked);
        verify(notifications).sendTracked(eq("telegram"), eq("chat-1"), eq("answer to second"), any());
    }

    private CompletableFuture<Void> start(String text) {
        return orchestrator.process(MessagingMessage.text("telegram", "chat-1", "user-1", text))
                .subscribeAsCompletionStage();
    }
}
