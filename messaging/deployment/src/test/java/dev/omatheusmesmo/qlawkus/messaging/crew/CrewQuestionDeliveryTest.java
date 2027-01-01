package dev.omatheusmesmo.qlawkus.messaging.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import jakarta.enterprise.inject.Instance;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import dev.omatheusmesmo.qlawkus.crew.CrewInteraction;
import dev.omatheusmesmo.qlawkus.crew.CrewQuestionPromptEvent;
import dev.omatheusmesmo.qlawkus.crew.CrewQuestionSettledEvent;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService;
import dev.omatheusmesmo.qlawkus.messaging.card.CompositeCardDeliveryTarget;
import io.smallrye.mutiny.Uni;

class CrewQuestionDeliveryTest {

    private static final String QID = "0123456789abcdef";
    private static final String CID = "fedcba9876543210";

    @Test
    void deliversQuestionToCrewThreadRecordsMessageRefAndUpdatesCardWhenSettled() {
        NotificationService notifications = mock(NotificationService.class);
        CompositeCardDeliveryTarget targets = mock(CompositeCardDeliveryTarget.class);
        when(targets.crewChatId("discord", CID)).thenReturn(Optional.of("thread-77"));

        CrewInteraction interaction = mock(CrewInteraction.class);
        @SuppressWarnings("unchecked")
        Instance<CrewInteraction> interactionInstance = mock(Instance.class);
        when(interactionInstance.isResolvable()).thenReturn(true);
        when(interactionInstance.get()).thenReturn(interaction);

        CrewQuestionCardUpdater updater = new CrewQuestionCardUpdater(notifications);
        CrewQuestionDeliveryListener listener = new CrewQuestionDeliveryListener(
                notifications, updater, targets, interactionInstance);

        MessageCard promptCard = MessageCard.builder(CardKind.QUESTION, CardState.NEEDS_YOU, "Worker question")
                .line(new OwnedText("Warning"))
                .line(new UntrustedText("Which repo?"))
                .action(new CardAction("a", "qc:" + QID + ":0", "/answer " + QID + " a", CardTone.NEUTRAL))
                .build();
        when(notifications.sendCardTracked("discord", "thread-77", promptCard, null))
                .thenReturn(Uni.createFrom().item(new NotificationService.DeliveryReport(
                        NotificationService.DeliveryStatus.SENT, 1, 1, null, null, Optional.of("msg-901"))));
        when(notifications.updateCard(any(), any(), any(), any(), any())).thenReturn(Uni.createFrom().voidItem());

        listener.deliver(new CrewQuestionPromptEvent("discord", "parent-9", CID, QID, promptCard));

        verify(interaction).recordQuestionMessageRef(QID, "discord", "thread-77", "msg-901");

        MessageCard settledCard = MessageCard.builder(CardKind.QUESTION, CardState.DONE, "Worker question")
                .line(new OwnedText("Warning"))
                .line(new UntrustedText("Which repo?"))
                .line(new OwnedText("Answered."))
                .build();
        updater.onSettled(new CrewQuestionSettledEvent(QID, settledCard));

        ArgumentCaptor<MessageCard> edited = ArgumentCaptor.forClass(MessageCard.class);
        verify(notifications).updateCard(eq("discord"), eq("thread-77"), eq("msg-901"), edited.capture(), eq(null));
        assertTrue(edited.getValue().actions().isEmpty());
        assertEquals(CardState.DONE, edited.getValue().state());

        updater.onSettled(new CrewQuestionSettledEvent(QID, settledCard));
        verify(notifications, times(1)).updateCard(eq("discord"), eq("thread-77"), eq("msg-901"), any(), eq(null));
    }

    @Test
    void deliveryAndCardUpdateFailuresAreSwallowedAndDoNotThrow() {
        NotificationService notifications = mock(NotificationService.class);
        CompositeCardDeliveryTarget targets = mock(CompositeCardDeliveryTarget.class);
        when(targets.crewChatId("discord", CID)).thenReturn(Optional.of("thread-77"));

        CrewInteraction interaction = mock(CrewInteraction.class);
        @SuppressWarnings("unchecked")
        Instance<CrewInteraction> interactionInstance = mock(Instance.class);
        when(interactionInstance.isResolvable()).thenReturn(true);
        when(interactionInstance.get()).thenReturn(interaction);

        CrewQuestionCardUpdater updater = new CrewQuestionCardUpdater(notifications);
        CrewQuestionDeliveryListener listener = new CrewQuestionDeliveryListener(
                notifications, updater, targets, interactionInstance);

        MessageCard promptCard = MessageCard.builder(CardKind.QUESTION, CardState.NEEDS_YOU, "Worker question")
                .line(new OwnedText("Warning"))
                .line(new UntrustedText("Which repo?"))
                .build();
        when(notifications.sendCardTracked("discord", "thread-77", promptCard, null))
                .thenReturn(Uni.createFrom().failure(new IllegalStateException("gateway down")));

        listener.deliver(new CrewQuestionPromptEvent("discord", "parent-9", CID, QID, promptCard));

        updater.shown(new CrewQuestionPromptEvent("discord", "parent-9", CID, QID, promptCard), "thread-77", "msg-902");
        when(notifications.updateCard(eq("discord"), eq("thread-77"), eq("msg-902"), any(), eq(null)))
                .thenReturn(Uni.createFrom().failure(new IllegalStateException("edit failed")));

        MessageCard settledCard = MessageCard.builder(CardKind.QUESTION, CardState.DONE, "Worker question")
                .line(new OwnedText("Answered."))
                .build();
        updater.onSettled(new CrewQuestionSettledEvent(QID, settledCard));

        verify(notifications).updateCard(eq("discord"), eq("thread-77"), eq("msg-902"), any(), eq(null));
    }

    @Test
    void updatesQuestionCardUsingPersistedMessageRefAfterRestart() {
        NotificationService notifications = mock(NotificationService.class);
        when(notifications.updateCard(any(), any(), any(), any(), any())).thenReturn(Uni.createFrom().voidItem());
        CrewQuestionCardUpdater updater = new CrewQuestionCardUpdater(notifications);

        MessageCard settledCard = MessageCard.builder(CardKind.QUESTION, CardState.FAILED, "Worker question")
                .line(new OwnedText("Worker stopped before answering."))
                .build();
        updater.onSettled(new CrewQuestionSettledEvent(QID, settledCard, "discord", "thread-77", "msg-903"));

        ArgumentCaptor<MessageCard> edited = ArgumentCaptor.forClass(MessageCard.class);
        verify(notifications).updateCard(eq("discord"), eq("thread-77"), eq("msg-903"), edited.capture(), eq(null));
        assertTrue(edited.getValue().actions().isEmpty());
        assertEquals(CardState.FAILED, edited.getValue().state());
    }
}
