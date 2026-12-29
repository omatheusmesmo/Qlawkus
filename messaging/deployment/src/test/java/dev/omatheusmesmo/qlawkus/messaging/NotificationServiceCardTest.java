package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.guard.canary.CanaryAlarm;
import io.smallrye.mutiny.Uni;

class NotificationServiceCardTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final MessageCard APPROVAL = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU,
            "Approval needed")
            .line(new OwnedText("Run the build."))
            .action(new CardAction("Approve", "qa:approve:" + ID, "/approve " + ID, CardTone.POSITIVE))
            .action(new CardAction("Deny", "qa:deny:" + ID, "/deny " + ID, CardTone.NEGATIVE))
            .build();

    private NotificationService service;
    private ProviderRegistry providerRegistry;

    @BeforeEach
    void setUp() {
        providerRegistry = mock(ProviderRegistry.class);
        service = new NotificationService(providerRegistry, null, mock(ChunkingService.class), null, CanaryAlarm.off());
    }

    @Test
    void aPlatformThatDoesNotRenderCardsReceivesTheTextFallbackInItsOwnFormat() {
        List<String> sent = new ArrayList<>();
        MessagingProvider textOnly = new MessagingProvider() {
            @Override
            public String providerId() {
                return "telegram";
            }

            @Override
            public MessagingFormat supportedFormat() {
                return MessagingFormat.TELEGRAM_MARKDOWN_V2;
            }

            @Override
            public Uni<MessagingResponse> receive(MessagingMessage message) {
                return Uni.createFrom().nullItem();
            }

            @Override
            public Uni<Void> send(String chatId, String text) {
                sent.add(chatId + "|" + text);
                return Uni.createFrom().voidItem();
            }
        };
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(textOnly));

        NotificationService.DeliveryReport report = service.sendCardTracked("telegram", "42", APPROVAL, null)
                .await().indefinitely();

        assertEquals(NotificationService.DeliveryStatus.SENT, report.status());
        assertEquals(List.of("42|◆ *Approval needed*\nRun the build\\.\n"
                + "Reply /approve or /deny followed by " + ID + "\\."), sent);
    }

    @Test
    void aFailedCardDeliveryIsReportedWithItsErrorTypeAndNoParts() {
        MessagingProvider failing = mock(MessagingProvider.class);
        when(failing.supportedFormat()).thenReturn(MessagingFormat.PLAIN_TEXT);
        when(failing.sendCard(anyString(), any())).thenReturn(Uni.createFrom().failure(new IllegalStateException("down")));
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(failing));

        NotificationService.DeliveryReport report = service.sendCardTracked("telegram", "42", APPROVAL, null)
                .await().indefinitely();

        assertEquals(NotificationService.DeliveryStatus.FAILED, report.status());
        assertEquals(0, report.acceptedParts());
        assertEquals("IllegalStateException", report.errorType());
    }

    @Test
    void aGroupOfCardsCannotSucceedWhenTheProviderRejectsOne() {
        MessagingProvider provider = mock(MessagingProvider.class);
        when(provider.sendCard(anyString(), any()))
                .thenReturn(Uni.createFrom().item(Optional.of("sent")))
                .thenReturn(Uni.createFrom().failure(new IllegalStateException("down")));
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(provider));

        assertThrows(IllegalStateException.class, () -> service
                .sendCards("telegram", "42", List.of(APPROVAL, APPROVAL), null).await().indefinitely());
    }

    @Test
    void aCardForAnInactiveProviderIsReportedAsNoProvider() {
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.empty());

        NotificationService.DeliveryReport report = service.sendCardTracked("telegram", "42", APPROVAL, null)
                .await().indefinitely();

        assertEquals(NotificationService.DeliveryStatus.NO_PROVIDER, report.status());
    }
}
