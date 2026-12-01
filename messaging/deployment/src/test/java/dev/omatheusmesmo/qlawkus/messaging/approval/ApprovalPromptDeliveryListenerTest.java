package dev.omatheusmesmo.qlawkus.messaging.approval;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.omatheusmesmo.qlawkus.approval.ApprovalPromptEvent;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService;
import io.smallrye.mutiny.Uni;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ApprovalPromptDeliveryListenerTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final MessageCard CARD = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU,
            "Approval needed").line(new OwnedText("Run the build.")).build();
    private static final ApprovalPromptEvent EVENT = new ApprovalPromptEvent("telegram", "42", ID, CARD);

    private NotificationService notifications;
    private ApprovalCardUpdater updater;
    private ApprovalPromptDeliveryListener listener;

    @BeforeEach
    void setUp() {
        notifications = mock(NotificationService.class);
        when(notifications.sendCardTracked(anyString(), anyString(), any(), any()))
                .thenReturn(Uni.createFrom().item(new NotificationService.DeliveryReport(
                        NotificationService.DeliveryStatus.SENT, 1, 1, null, null, Optional.of("m1"))));
        updater = mock(ApprovalCardUpdater.class);
        listener = new ApprovalPromptDeliveryListener(notifications, updater);
    }

    @Test
    void thePromptIsDeliveredAsItsApprovalCardToTheChatTheRequestCameFrom() {
        listener.deliver(EVENT);

        verify(notifications).sendCardTracked(eq("telegram"), eq("42"), eq(CARD), isNull());
    }

    @Test
    void theCardsMessageIsRememberedSoTheDecisionCanEditIt() {
        listener.deliver(EVENT);

        verify(updater).shown(EVENT, "m1");
    }
}
