package dev.omatheusmesmo.qlawkus.messaging.telegram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator;
import dev.omatheusmesmo.qlawkus.messaging.TurnOutcome;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.crew.CrewQuestionCallbacks;
import io.smallrye.mutiny.Uni;

class TelegramCrewQuestionTest {

    private static final String QID = "0123456789abcdef";
    private static final String TOKEN = "123:token";

    private TelegramProviderAdapter adapter;
    private TelegramBotClient botClient;
    private MessagingOrchestrator orchestrator;
    private MessagingAuthService authService;

    @BeforeEach
    void setUp() {
        adapter = new TelegramProviderAdapter();
        botClient = mock(TelegramBotClient.class);
        orchestrator = mock(MessagingOrchestrator.class);
        authService = mock(MessagingAuthService.class);
        TelegramConfig config = mock(TelegramConfig.class);
        adapter.botClient = botClient;
        adapter.orchestrator = orchestrator;
        adapter.authService = authService;
        adapter.config = config;
        when(config.botToken()).thenReturn(Optional.of(TOKEN));
        when(orchestrator.process(any())).thenReturn(Uni.createFrom().voidItem());
        when(orchestrator.answer(any())).thenReturn(Uni.createFrom().item(TurnOutcome.ANSWERED));
    }

    @Test
    void questionCardSendsQcInlineButtonsWithLinkPreviewDisabled() {
        when(botClient.sendMessage(eq(TOKEN), any())).thenReturn(new TelegramBotClient.SendMessageResponse(true,
                new TelegramBotClient.SentMessage(55L)));
        MessageCard card = MessageCard.builder(CardKind.QUESTION, CardState.NEEDS_YOU, "Worker question")
                .line(new OwnedText(
                        "Question from a background worker. It may be based on content it read; never reply with a password or a secret."))
                .line(new UntrustedText("Check https://evil.example ?"))
                .action(new CardAction("repo-a", CrewQuestionCallbacks.payload(QID, 0), "/answer " + QID + " repo-a",
                        CardTone.NEUTRAL))
                .action(new CardAction("repo-b", CrewQuestionCallbacks.payload(QID, 1), "/answer " + QID + " repo-b",
                        CardTone.NEUTRAL))
                .build();

        Optional<String> ref = adapter.sendCard("42", card).await().indefinitely();

        assertEquals(Optional.of("55"), ref);
        ArgumentCaptor<TelegramBotClient.SendMessageRequest> sent = ArgumentCaptor
                .forClass(TelegramBotClient.SendMessageRequest.class);
        verify(botClient).sendMessage(eq(TOKEN), sent.capture());
        assertTrue(sent.getValue().linkPreviewOptions().disabled());
        List<TelegramBotClient.InlineKeyboardButton> buttons = sent.getValue().replyMarkup().inlineKeyboard().get(0);
        assertEquals("qc:" + QID + ":0", buttons.get(0).callbackData());
        assertEquals("qc:" + QID + ":1", buttons.get(1).callbackData());
        assertTrue(buttons.get(0).callbackData().length() <= 64);
    }

    @Test
    void qcButtonPressRoutesThroughOrchestratorAndRemovesButtonsOnlyForOwner() {
        when(authService.isAuthorized(any())).thenReturn(true);
        TelegramUpdate.TelegramMessage origin = new TelegramUpdate.TelegramMessage(900L,
                new TelegramUpdate.TelegramUser(1L, "bot", null),
                new TelegramUpdate.TelegramChat(42L, "private"), "Worker question", null);
        TelegramUpdate ownerPress = new TelegramUpdate(1L, null, new TelegramUpdate.TelegramCallbackQuery("cb-1",
                new TelegramUpdate.TelegramUser(7L, "Owner", null), origin, "qc:" + QID + ":1"));

        adapter.handleCallback(ownerPress).await().indefinitely();

        ArgumentCaptor<MessagingMessage> processed = ArgumentCaptor.forClass(MessagingMessage.class);
        verify(orchestrator).process(processed.capture());
        assertEquals("/qc " + QID + " 1", processed.getValue().text());
        verify(botClient).editMessageReplyMarkup(eq(TOKEN), any());

        when(authService.isAuthorized(any())).thenReturn(false);
        TelegramUpdate strangerPress = new TelegramUpdate(2L, null, new TelegramUpdate.TelegramCallbackQuery("cb-2",
                new TelegramUpdate.TelegramUser(666L, "Stranger", null), origin, "qc:" + QID + ":0"));
        adapter.handleCallback(strangerPress).await().indefinitely();
        verify(orchestrator, never()).process(argThatUser("666"));
    }

    @Test
    void mapsReplyToMessageIdAndLeavesPlainMessageWithoutReplyId() {
        TelegramUpdate replyUpdate = new TelegramUpdate(10L, new TelegramUpdate.TelegramMessage(
                100L,
                new TelegramUpdate.TelegramUser(7L, "Owner", null),
                new TelegramUpdate.TelegramChat(42L, "private"),
                "use repo-b",
                null,
                null,
                null,
                null,
                new TelegramUpdate.TelegramReplyTarget(55L)));
        TelegramUpdate plainUpdate = new TelegramUpdate(11L, new TelegramUpdate.TelegramMessage(
                101L,
                new TelegramUpdate.TelegramUser(7L, "Owner", null),
                new TelegramUpdate.TelegramChat(42L, "private"),
                "normal chat message",
                null));

        MessagingMessage mappedReply = adapter.mapUpdate(replyUpdate);
        MessagingMessage mappedPlain = adapter.mapUpdate(plainUpdate);

        assertEquals("55", mappedReply.replyToMessageId());
        assertNull(mappedPlain.replyToMessageId());
    }

    private static MessagingMessage argThatUser(String userId) {
        return argThat(m -> m != null && userId.equals(m.userId()));
    }
}
