package dev.omatheusmesmo.qlawkus.messaging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.TurnReply;
import dev.omatheusmesmo.qlawkus.feedback.Rating;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryReport;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryStatus;
import dev.omatheusmesmo.qlawkus.messaging.feedback.ReplyReaction;
import io.smallrye.mutiny.Uni;

class MessagingOrchestratorReactionTest {

    private static final MessagingMessage QUESTION = MessagingMessage.text("telegram", "42", "7", "hello");
    private static final List<SentMessage> PARTS = List.of(new SentMessage("42", "1"), new SentMessage("42", "2"));
    private static final ReplyReaction THUMB = new ReplyReaction("telegram", "42", "7", "2", Optional.of(Rating.HELPFUL),
            Optional.empty());

    private final OrchestratorFixture orchestrator = new OrchestratorFixture();
    private final AgentRunner runner = mock(AgentRunner.class);

    @Test
    void everyPartOfAReplyIsRememberedWithItsTurn() {
        answerWith(new TurnReply("Hi there!", "turn-1"));

        orchestrator.process(QUESTION).await().indefinitely();

        verify(orchestrator.marks).remember("telegram", PARTS, ConversationId.SHARED, "turn-1");
    }

    @Test
    void aNoticeThatIsNoReplyOfTheModelCannotBeMarked() {
        answerWith(TurnReply.notice("The model is not available."));

        orchestrator.process(QUESTION).await().indefinitely();

        verify(orchestrator.marks, never()).remember(any(), any(), any(), any());
    }

    @Test
    void theOwnersReactionMarksTheReply() {
        orchestrator.react(THUMB).await().indefinitely();

        verify(orchestrator.marks).apply(THUMB);
    }

    @Test
    void aGuestAndAStrangerMarkNothing() {
        when(orchestrator.authService.isGuest(any())).thenReturn(true);
        orchestrator.react(THUMB).await().indefinitely();

        when(orchestrator.authService.isGuest(any())).thenReturn(false);
        when(orchestrator.authService.isAuthorized(any())).thenReturn(false);
        orchestrator.react(THUMB).await().indefinitely();

        verify(orchestrator.marks, never()).apply(any());
    }

    private void answerWith(TurnReply reply) {
        orchestrator.agentRunnerInstance = OrchestratorFixture.instanceOf(runner);
        when(runner.reply(anyString(), anyString())).thenReturn(reply);
        when(orchestrator.notificationService.sendTracked(any(), any(), any(), any())).thenReturn(Uni.createFrom()
                .item(new DeliveryReport(DeliveryStatus.SENT, 2, 2, null, null, Optional.empty(), PARTS)));
    }
}
