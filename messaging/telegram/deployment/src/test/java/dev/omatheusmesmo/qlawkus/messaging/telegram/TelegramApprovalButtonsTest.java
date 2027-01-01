package dev.omatheusmesmo.qlawkus.messaging.telegram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalCallbacks;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import io.smallrye.mutiny.Uni;

class TelegramApprovalButtonsTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final String TOKEN = "123:token";

    private TelegramProviderAdapter adapter;
    private TelegramBotClient botClient;
    private TelegramConfig config;
    private MessagingOrchestrator orchestrator;
    private MessagingAuthService authService;

    @BeforeEach
    void setUp() {
        botClient = mock(TelegramBotClient.class);
        orchestrator = mock(MessagingOrchestrator.class);
        authService = mock(MessagingAuthService.class);
        config = mock(TelegramConfig.class);
        adapter = new TelegramProviderAdapter(config, botClient, orchestrator, authService, null, null);
        when(config.botToken()).thenReturn(Optional.of(TOKEN));
        when(orchestrator.process(any())).thenReturn(Uni.createFrom().voidItem());
    }

    @Test
    void theApprovalCardIsSentAsMarkdownV2WithApproveAndDenyButtonsAndNoLinkPreview() {
        when(botClient.sendMessage(eq(TOKEN), any())).thenReturn(new TelegramBotClient.SendMessageResponse(true,
                new TelegramBotClient.SentMessage(55L)));

        Optional<String> ref = adapter.sendCard("42", approval()).await().indefinitely();

        assertEquals(Optional.of("55"), ref);
        ArgumentCaptor<TelegramBotClient.SendMessageRequest> sent = ArgumentCaptor
                .forClass(TelegramBotClient.SendMessageRequest.class);
        verify(botClient).sendMessage(eq(TOKEN), sent.capture());
        TelegramBotClient.SendMessageRequest request = sent.getValue();
        assertEquals("42", request.chatId());
        assertEquals("\u25C6 *Approval needed*\nRun the build\\.", request.text());
        assertEquals("MarkdownV2", request.parseMode());
        assertTrue(request.linkPreviewOptions().disabled());
        List<TelegramBotClient.InlineKeyboardButton> row = request.replyMarkup().inlineKeyboard().get(0);
        assertEquals(ApprovalCards.approvePayload(ID), row.get(0).callbackData());
        assertEquals(ApprovalCards.denyPayload(ID), row.get(1).callbackData());
    }

    @Test
    void aGrantableCardCarriesTheGrantButtonAndItsPressRunsTheApproveCommandThatGrants() {
        when(botClient.sendMessage(eq(TOKEN), any())).thenReturn(new TelegramBotClient.SendMessageResponse(true,
                new TelegramBotClient.SentMessage(55L)));
        when(authService.mayCommand(any())).thenReturn(true);

        adapter.sendCard("42", grantable()).await().indefinitely();

        ArgumentCaptor<TelegramBotClient.SendMessageRequest> sent = ArgumentCaptor
                .forClass(TelegramBotClient.SendMessageRequest.class);
        verify(botClient).sendMessage(eq(TOKEN), sent.capture());
        List<TelegramBotClient.InlineKeyboardButton> row = sent.getValue().replyMarkup().inlineKeyboard().get(0);
        assertEquals(3, row.size());
        assertEquals("Allow for 1 h", row.get(2).text());
        assertEquals(ApprovalCards.grantPayload(ID), row.get(2).callbackData());

        adapter.handleCallback(press("7", "42", 900L, ApprovalCallbacks.grant(ID))).await().indefinitely();

        ArgumentCaptor<MessagingMessage> processed = ArgumentCaptor.forClass(MessagingMessage.class);
        verify(orchestrator).process(processed.capture());
        assertEquals("/approve " + ID + " grant", processed.getValue().text());
        assertEquals("7", processed.getValue().userId());
    }

    @Test
    void aCardWithoutActionsIsSentWithoutAKeyboard() {
        when(botClient.sendMessage(eq(TOKEN), any())).thenReturn(new TelegramBotClient.SendMessageResponse(true,
                new TelegramBotClient.SentMessage(55L)));
        MessageCard notice = MessageCard.builder(CardKind.NOTICE, CardState.DONE, "Finished")
                .line(new OwnedText("Report ready.")).build();

        adapter.sendCard("42", notice).await().indefinitely();

        ArgumentCaptor<TelegramBotClient.SendMessageRequest> sent = ArgumentCaptor
                .forClass(TelegramBotClient.SendMessageRequest.class);
        verify(botClient).sendMessage(eq(TOKEN), sent.capture());
        assertNull(sent.getValue().replyMarkup());
        assertEquals("MarkdownV2", sent.getValue().parseMode());
    }

    @Test
    void aFailedNativeSendFallsBackToPlainTextWithTheCommandsSoTheOwnerStillSeesTheRequest() {
        doThrow(new IllegalStateException("blocked")).when(botClient)
                .sendMessage(eq(TOKEN), argThat(request -> request.replyMarkup() != null));
        doReturn(new TelegramBotClient.SendMessageResponse(true, new TelegramBotClient.SentMessage(55L)))
                .when(botClient).sendMessage(eq(TOKEN), argThat(request -> request.parseMode() == null));

        assertEquals(Optional.of("55"), adapter.sendCard("42", approval()).await().indefinitely());

        ArgumentCaptor<TelegramBotClient.SendMessageRequest> sent = ArgumentCaptor
                .forClass(TelegramBotClient.SendMessageRequest.class);
        verify(botClient, times(2)).sendMessage(eq(TOKEN), sent.capture());
        TelegramBotClient.SendMessageRequest text = sent.getAllValues().get(1);
        assertNull(text.replyMarkup());
        assertNull(text.parseMode());
        assertEquals("\u25C6 Approval needed\nRun the build.\nReply /approve or /deny followed by " + ID + ".",
                text.text());
    }

    @Test
    void anEditSendsTheTextWithMarkdownV2ThenReplacesTheButtons() {
        adapter.updateCard("42", "55", approval()).await().indefinitely();

        InOrder order = inOrder(botClient);
        ArgumentCaptor<TelegramBotClient.EditMessageTextRequest> text = ArgumentCaptor
                .forClass(TelegramBotClient.EditMessageTextRequest.class);
        order.verify(botClient).editMessageText(eq(TOKEN), text.capture());
        assertEquals(55L, text.getValue().messageId());
        assertEquals("MarkdownV2", text.getValue().parseMode());
        assertEquals("\u25C6 *Approval needed*\nRun the build\\.", text.getValue().text());
        ArgumentCaptor<TelegramBotClient.EditMessageReplyMarkupRequest> markup = ArgumentCaptor
                .forClass(TelegramBotClient.EditMessageReplyMarkupRequest.class);
        order.verify(botClient).editMessageReplyMarkup(eq(TOKEN), markup.capture());
        assertEquals(55L, markup.getValue().messageId());
        assertEquals(ApprovalCards.approvePayload(ID),
                markup.getValue().replyMarkup().inlineKeyboard().get(0).get(0).callbackData());
    }

    @Test
    void aFailedEditSendsTheCardAgainAsANewMessage() {
        doThrow(new IllegalStateException("message to edit not found")).when(botClient)
                .editMessageText(eq(TOKEN), any());
        when(botClient.sendMessage(eq(TOKEN), any())).thenReturn(new TelegramBotClient.SendMessageResponse(true,
                new TelegramBotClient.SentMessage(56L)));

        Optional<String> ref = adapter.updateCard("42", "55", approval()).await().indefinitely();

        assertEquals(Optional.of("56"), ref);
        verify(botClient).sendMessage(eq(TOKEN), any());
    }

    @Test
    void withoutABotTokenTheCardCannotBeSent() {
        when(config.botToken()).thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class, () -> adapter.sendCard("42", approval()).await().indefinitely());
        verifyNoInteractions(botClient);
    }

    @Test
    void theOwnersPressRunsThePlainApproveCommandAndRemovesTheButtons() {
        when(authService.mayCommand(any())).thenReturn(true);

        adapter.handleCallback(press("7", "42", 900L, ApprovalCallbacks.approve(ID))).await().indefinitely();

        ArgumentCaptor<MessagingMessage> processed = ArgumentCaptor.forClass(MessagingMessage.class);
        verify(orchestrator).process(processed.capture());
        assertEquals("/approve " + ID, processed.getValue().text());
        assertEquals("7", processed.getValue().userId());
        assertEquals("42", processed.getValue().chatId());
        verify(botClient).answerCallbackQuery(eq(TOKEN), any());
        ArgumentCaptor<TelegramBotClient.EditMessageReplyMarkupRequest> edit = ArgumentCaptor
                .forClass(TelegramBotClient.EditMessageReplyMarkupRequest.class);
        verify(botClient).editMessageReplyMarkup(eq(TOKEN), edit.capture());
        assertEquals(900L, edit.getValue().messageId());
        assertTrue(edit.getValue().replyMarkup().inlineKeyboard().isEmpty());
    }

    @Test
    void aDenyPressRunsTheDenyCommand() {
        when(authService.mayCommand(any())).thenReturn(true);

        adapter.handleCallback(press("7", "42", 900L, ApprovalCallbacks.deny(ID))).await().indefinitely();

        ArgumentCaptor<MessagingMessage> processed = ArgumentCaptor.forClass(MessagingMessage.class);
        verify(orchestrator).process(processed.capture());
        assertEquals("/deny " + ID, processed.getValue().text());
    }

    @Test
    void anAllowlistedPermissionPressRunsItsCommandAndKeepsTheMatrixKeyboard() {
        when(authService.mayCommand(any())).thenReturn(true);

        adapter.handleCallback(press("7", "42", 900L, "qp:c:calendar:delete")).await().indefinitely();

        ArgumentCaptor<MessagingMessage> processed = ArgumentCaptor.forClass(MessagingMessage.class);
        verify(orchestrator).process(processed.capture());
        assertEquals("/permissions cycle calendar delete", processed.getValue().text());
        assertEquals("7", processed.getValue().userId());
        verify(botClient).answerCallbackQuery(eq(TOKEN), any());
        verify(botClient, never()).editMessageReplyMarkup(any(), any());
    }

    @Test
    void aPermissionPressByANonOwnerDoesNotChangePolicyOrRemoveTheKeyboard() {
        when(authService.mayCommand(any())).thenReturn(false);

        adapter.handleCallback(press("666", "42", 900L, "qp:p:readonly")).await().indefinitely();

        verify(orchestrator, never()).process(any());
        verify(botClient).answerCallbackQuery(eq(TOKEN), any());
        verify(botClient, never()).editMessageReplyMarkup(any(), any());
    }

    @Test
    void aPressByANonOwnerDecidesNothingAndLeavesTheButtonsForTheOwner() {
        when(authService.mayCommand(any())).thenReturn(false);

        adapter.handleCallback(press("666", "42", 900L, ApprovalCallbacks.approve(ID))).await().indefinitely();

        verify(orchestrator, never()).process(any());
        verify(botClient, never()).editMessageReplyMarkup(any(), any());
        ArgumentCaptor<TelegramBotClient.AnswerCallbackQueryRequest> answer = ArgumentCaptor
                .forClass(TelegramBotClient.AnswerCallbackQueryRequest.class);
        verify(botClient).answerCallbackQuery(eq(TOKEN), answer.capture());
        assertEquals("cb-1", answer.getValue().callbackQueryId());
    }

    @Test
    void aForgedPayloadIsAcknowledgedAndNeverProcessed() {
        when(authService.mayCommand(any())).thenReturn(true);

        adapter.handleCallback(press("7", "42", 900L, "qa:approve:not-a-real-id")).await().indefinitely();
        adapter.handleCallback(press("7", "42", 900L, "something-else")).await().indefinitely();

        verify(orchestrator, never()).process(any());
        verify(botClient, never()).editMessageReplyMarkup(any(), any());
    }

    @Test
    void aFailedDecisionKeepsTheButtonsSoTheOwnerCanTryAgain() {
        when(authService.mayCommand(any())).thenReturn(true);
        when(orchestrator.process(any())).thenReturn(Uni.createFrom().failure(new IllegalStateException("down")));

        adapter.handleCallback(press("7", "42", 900L, ApprovalCallbacks.approve(ID))).await().indefinitely();

        verify(botClient, never()).editMessageReplyMarkup(any(), any());
        verify(botClient).answerCallbackQuery(eq(TOKEN), any());
    }

    @Test
    void aPressWithNoOriginatingMessageIsIgnored() {
        when(authService.mayCommand(any())).thenReturn(true);
        TelegramUpdate update = new TelegramUpdate(1L, null, new TelegramUpdate.TelegramCallbackQuery("cb-1",
                new TelegramUpdate.TelegramUser(7L, "Owner", null), null, ApprovalCallbacks.approve(ID)));

        adapter.handleCallback(update).await().indefinitely();

        verify(orchestrator, never()).process(any());
    }

    private static MessageCard grantable() {
        return MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, "Approval needed")
                .line(new OwnedText("Run the build."))
                .action(new CardAction("Approve", ApprovalCards.approvePayload(ID), "/approve " + ID, CardTone.POSITIVE))
                .action(new CardAction("Deny", ApprovalCards.denyPayload(ID), "/deny " + ID, CardTone.NEGATIVE))
                .action(new CardAction("Allow for 1 h", ApprovalCards.grantPayload(ID), "/approve " + ID + " grant",
                        CardTone.NEUTRAL))
                .build();
    }

    private static MessageCard approval() {
        return MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, "Approval needed")
                .line(new OwnedText("Run the build."))
                .action(new CardAction("Approve", ApprovalCards.approvePayload(ID), "/approve " + ID, CardTone.POSITIVE))
                .action(new CardAction("Deny", ApprovalCards.denyPayload(ID), "/deny " + ID, CardTone.NEGATIVE))
                .build();
    }

    private static TelegramUpdate press(String userId, String chatId, long messageId, String data) {
        TelegramUpdate.TelegramMessage origin = new TelegramUpdate.TelegramMessage(messageId,
                new TelegramUpdate.TelegramUser(1L, "bot", null),
                new TelegramUpdate.TelegramChat(Long.parseLong(chatId), "private"), "Approval needed", null);
        return new TelegramUpdate(1L, null, new TelegramUpdate.TelegramCallbackQuery("cb-1",
                new TelegramUpdate.TelegramUser(Long.parseLong(userId), "Someone", null), origin, data));
    }
}
