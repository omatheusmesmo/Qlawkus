package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.TurnReply;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalCommands;
import io.smallrye.mutiny.Uni;

/**
 * Pins that a message sent while the agent is still answering waits for that turn, in order, with the owner
 * told it is queued, and that a command which never reaches the model is not held behind the turn.
 */
@Timeout(30)
class MessagingOrchestratorQueueTest {

    private OrchestratorFixture orchestrator;
    private AgentRunner agentRunner;
    private NotificationService notifications;
    private ApprovalCommands approvals;
    private final CountDownLatch firstTurnRunning = new CountDownLatch(1);
    private final CountDownLatch finishFirstTurn = new CountDownLatch(1);
    private final List<String> asked = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        orchestrator = new OrchestratorFixture();
        agentRunner = mock(AgentRunner.class);
        notifications = orchestrator.notificationService;
        approvals = orchestrator.approvalCommands;
        when(approvals.handle(any(), any())).thenReturn("Approved.");
        orchestrator.agentRunnerInstance = OrchestratorFixture.instanceOf(agentRunner);

        when(agentRunner.reply(any(), any())).thenAnswer(call -> {
            String text = call.getArgument(1);
            asked.add(text);
            if (text.equals("first")) {
                firstTurnRunning.countDown();
                finishFirstTurn.await();
            }
            return TurnReply.notice("answer to " + text);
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
    void theNextMessageWaitsForTheReplyBeforeItToBeDelivered() throws Exception {
        CompletableFuture<NotificationService.DeliveryReport> delivery = new CompletableFuture<>();
        when(notifications.sendTracked(any(), any(), eq("answer to first"), any()))
                .thenReturn(Uni.createFrom().completionStage(delivery));
        finishFirstTurn.countDown();
        CompletableFuture<Void> first = start("first");
        verify(notifications, timeout(5000)).sendTracked(any(), any(), eq("answer to first"), any());

        CompletableFuture<Void> second = start("second");
        Thread.sleep(300);

        assertEquals(List.of("first"), asked, "the reply to the first message is still on its way");

        delivery.complete(OrchestratorFixture.sent().await().indefinitely());
        first.get(5, TimeUnit.SECONDS);
        second.get(5, TimeUnit.SECONDS);
        assertEquals(List.of("first", "second"), asked);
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
        }).when(agentRunner).reply(any(), eq("first"));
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
