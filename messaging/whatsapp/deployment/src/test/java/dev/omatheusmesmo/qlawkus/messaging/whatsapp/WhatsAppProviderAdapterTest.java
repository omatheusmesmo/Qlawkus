package dev.omatheusmesmo.qlawkus.messaging.whatsapp;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.feedback.Rating;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities.Feature;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator;
import dev.omatheusmesmo.qlawkus.messaging.SentMessage;
import dev.omatheusmesmo.qlawkus.messaging.card.CardTextRenderer;
import dev.omatheusmesmo.qlawkus.messaging.feedback.ReplyReaction;
import io.smallrye.mutiny.Uni;

class WhatsAppProviderAdapterTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final String TO = "5511999999999";

    private WhatsAppProviderAdapter adapter;
    private WhatsAppApiClient apiClient;
    private WhatsAppConfig config;
    private MessagingOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        apiClient = Mockito.mock(WhatsAppApiClient.class);
        config = Mockito.mock(WhatsAppConfig.class);
        orchestrator = Mockito.mock(MessagingOrchestrator.class);

        adapter = new WhatsAppProviderAdapter(config, apiClient, orchestrator);

        when(config.accessToken()).thenReturn("access-token");
        when(config.phoneNumberId()).thenReturn("phone-id");
        when(orchestrator.process(any())).thenReturn(Uni.createFrom().voidItem());
    }

    @Test
    void aSentTextNamesItsMessageWhenMetaReportsOne() {
        when(apiClient.sendMessage(any(), any(), any())).thenReturn(
                new WhatsAppApiClient.SendMessageResponse(List.of(new WhatsAppApiClient.MessageId("wamid.1"))), null, null);

        assertEquals(Optional.of(new SentMessage(TO, "wamid.1")),
                adapter.sendText(TO, Optional.empty(), "done").await().indefinitely());
        assertEquals(Optional.empty(), adapter.sendText(TO, Optional.empty(), "done").await().indefinitely());
    }

    @Test
    void aThumbIsPassedOnAReactionTakenAwayHasNoEmojiAndAnyOtherIsNotPassedOn() {
        when(orchestrator.react(any())).thenReturn(Uni.createFrom().voidItem());

        adapter.handleReaction(reaction("\uD83C\uDF89")).await().indefinitely();
        verify(orchestrator, never()).react(any());

        adapter.handleReaction(reaction("\uD83D\uDC4E")).await().indefinitely();
        verify(orchestrator).react(new ReplyReaction("whatsapp", TO, TO, "wamid.1", Optional.of(Rating.NOT_HELPFUL),
                Optional.empty()));

        adapter.handleReaction(reaction("")).await().indefinitely();
        verify(orchestrator).react(new ReplyReaction("whatsapp", TO, TO, "wamid.1", Optional.empty(), Optional.empty()));
    }

    private static WhatsAppEvent.Message reaction(String emoji) {
        return new WhatsAppEvent.Message("msg-9", TO, "reaction", null, null, null,
                new WhatsAppEvent.Reaction("wamid.1", emoji));
    }

    @Test
    void providerId_isWhatsApp() {
        assertEquals("whatsapp", adapter.providerId());
    }

    @Test
    void supportedFormat_isWhatsAppHtml() {
        assertEquals(MessagingFormat.WHATSAPP_HTML, adapter.supportedFormat());
    }

    @Test
    void mapEvent_textMessage_mapsCorrectly() {
        WhatsAppEvent.Message message = new WhatsAppEvent.Message(
                "msg-1", TO, "text",
                new WhatsAppEvent.Text("hello"), null, null);

        MessagingMessage msg = adapter.mapEvent(message);

        assertEquals("whatsapp", msg.providerId());
        assertEquals(TO, msg.chatId());
        assertEquals(TO, msg.userId());
        assertEquals("hello", msg.text());
    }

    @Test
    void mapEvent_audioMessage_textIsEmpty() {
        WhatsAppEvent.Message message = new WhatsAppEvent.Message(
                "msg-2", TO, "audio",
                null, new WhatsAppEvent.Audio("file-id"), null);

        MessagingMessage msg = adapter.mapEvent(message);
        assertEquals("", msg.text());
    }

    @Test
    void send_callsApiClientWithBearerToken() {
        adapter.send(TO, "hello").await().indefinitely();

        verify(apiClient).sendMessage(
                eq("phone-id"),
                eq("Bearer access-token"),
                argThat(req -> TO.equals(req.to()) && "hello".equals(req.text().body())));
    }

    @Test
    void send_disablesLinkPreviews() {
        adapter.send(TO, "see https://example.com").await().indefinitely();

        verify(apiClient).sendMessage(any(), any(),
                argThat(req -> req.text() != null && !req.text().previewUrl()));
    }

    @Test
    void send_apiThrows_propagatesToTheCaller() {
        doThrow(new RuntimeException("api error")).when(apiClient).sendMessage(any(), any(), any());

        assertThrows(RuntimeException.class, () -> adapter.send(TO, "hi").await().indefinitely());
    }

    @Test
    void sendCard_withTwoOptions_sendsReplyButtons() {
        adapter.sendCard(TO, card(2)).await().indefinitely();

        verify(apiClient).sendMessage(eq("phone-id"), eq("Bearer access-token"),
                argThat(req -> "interactive".equals(req.type())
                        && req.text() == null
                        && "button".equals(req.interactive().type())
                        && req.interactive().action().buttons().size() == 2));
    }

    @Test
    void sendCard_withFourOptions_sendsAList() {
        adapter.sendCard(TO, card(4)).await().indefinitely();

        verify(apiClient).sendMessage(any(), any(),
                argThat(req -> "interactive".equals(req.type()) && "list".equals(req.interactive().type())));
    }

    @Test
    void sendCard_withoutOptions_sendsTheTextCard() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.DONE, "Crew finished")
                .line(new OwnedText("Three tasks done."))
                .build();

        assertEquals(Optional.empty(), adapter.sendCard(TO, card).await().indefinitely());

        verify(apiClient).sendMessage(any(), any(),
                argThat(req -> "text".equals(req.type())
                        && CardTextRenderer.render(card, MessagingFormat.WHATSAPP_HTML).equals(req.text().body())));
    }

    @Test
    void sendCard_whenMetaRefusesTheButtons_sendsTheTextCardWithTheCommands() {
        doThrow(new RuntimeException("(#131009) Parameter value is not valid"))
                .when(apiClient).sendMessage(any(), any(), argThat(req -> "interactive".equals(req.type())));

        adapter.sendCard(TO, card(2)).await().indefinitely();

        verify(apiClient).sendMessage(any(), any(),
                argThat(req -> "text".equals(req.type())
                        && req.text().body().endsWith("Reply /approve or /deny followed by " + ID + ".")));
    }

    @Test
    void updateCard_forAnIntermediateState_sendsNothing() {
        MessageCard working = MessageCard.builder(CardKind.CREW, CardState.WORKING, "Crew running").build();

        assertEquals(Optional.empty(), adapter.updateCard(TO, "wamid.1", working).await().indefinitely());

        verify(apiClient, never()).sendMessage(any(), any(), any());
    }

    @Test
    void updateCard_forAFinalState_sendsOneHeadlineLine() {
        MessageCard done = MessageCard.builder(CardKind.CREW, CardState.DONE, "Crew finished")
                .line(new OwnedText("Three tasks done."))
                .build();

        assertEquals(Optional.empty(), adapter.updateCard(TO, "wamid.1", done).await().indefinitely());

        verify(apiClient, times(1)).sendMessage(any(), any(),
                argThat(req -> "text".equals(req.type()) && (BrandMarks.DONE + " *Crew finished*").equals(req.text().body())));
    }

    @Test
    void buttonPress_fromTheOwner_isHandedToTheOrchestratorAsTheTypedCommand() {
        adapter.handleButtonReply(buttonReply(ApprovalCards.approvePayload(ID))).await().indefinitely();

        verify(orchestrator).process(argThat(message -> ("/approve " + ID).equals(message.text())
                && TO.equals(message.userId())
                && "whatsapp".equals(message.providerId())));
    }

    @Test
    void sessionButtonsAndListRowsEachRunTheTypedCommandOnce() {
        adapter.handleButtonReply(buttonReply("sc:r:task-invoices")).await().indefinitely();
        var list = new WhatsAppEvent.InteractiveReply("list_reply", null,
                new WhatsAppEvent.Reply("sc:m:all", "More sessions"));
        adapter.handleButtonReply(new WhatsAppEvent.Message("msg-4", TO, "interactive", null, null, list))
                .await().indefinitely();

        verify(orchestrator).process(MessagingMessage.text("whatsapp", TO, TO, "/resume task-invoices"));
        verify(orchestrator).process(MessagingMessage.text("whatsapp", TO, TO, "/sessions all"));
        verifyNoMoreInteractions(orchestrator);
    }

    @Test
    void buttonPress_withAPayloadThisFeatureDidNotCreate_isIgnored() {
        adapter.handleButtonReply(buttonReply("qa:approve:not-an-id")).await().indefinitely();

        verify(orchestrator, never()).process(any());
    }

    private static WhatsAppEvent.Message buttonReply(String payload) {
        return new WhatsAppEvent.Message("msg-3", TO, "interactive", null, null,
                new WhatsAppEvent.InteractiveReply("button_reply", new WhatsAppEvent.Reply(payload, "Approve"), null));
    }

    private static MessageCard card(int options) {
        MessageCard.Builder builder = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, "Approval needed")
                .line(new OwnedText("Qlawkus wants to run a shell command."))
                .action(new CardAction("Approve", ApprovalCards.approvePayload(ID), "/approve " + ID, CardTone.POSITIVE))
                .action(new CardAction("Deny", ApprovalCards.denyPayload(ID), "/deny " + ID, CardTone.NEGATIVE));
        for (int i = 2; i < options; i++) {
            builder.action(new CardAction("Later " + i, "qa:later" + i + ":" + ID, "/later", CardTone.NEUTRAL));
        }
        return builder.build();
    }

    @Test
    void declaresTheCapabilitiesThisAdapterHasToday() {
        ChannelCapabilities expected = ChannelCapabilities.of(65536, 10, Feature.BUTTONS);

        assertEquals(expected, adapter.capabilities());
    }
}
