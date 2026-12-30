package dev.omatheusmesmo.qlawkus.messaging.slack;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.brand.BrandTokens;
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
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.feedback.ReplyReaction;
import io.smallrye.mutiny.Uni;
import tools.jackson.databind.ObjectMapper;

class SlackProviderAdapterTest {

    private static final BrandTokens BRAND = new BrandTokens("Qlawkus", "#F5821F", "#43A35F", "#C0392B",
            Optional.empty(), "Your own agent, on your own machine.");
    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final String TS = "1700000000.000100";

    private SlackProviderAdapter adapter;
    private SlackApiClient apiClient;
    private SlackConfig config;
    private MessagingOrchestrator orchestrator;
    private MessagingAuthService authService;

    @BeforeEach
    void setUp() {
        apiClient = Mockito.mock(SlackApiClient.class);
        config = Mockito.mock(SlackConfig.class);
        orchestrator = Mockito.mock(MessagingOrchestrator.class);

        authService = Mockito.mock(MessagingAuthService.class);
        adapter = new SlackProviderAdapter(config, apiClient, orchestrator, BRAND,
                new SlackSessionThreads(new InMemorySessionStore(), apiClient, config), authService);

        when(apiClient.postMessage(any(), any())).thenReturn(new SlackApiClient.ApiResponse(true, TS, null));
        when(config.botToken()).thenReturn("xoxb-test-token");
        when(orchestrator.process(any())).thenReturn(Uni.createFrom().voidItem());
    }

    @Test
    void aSentTextNamesItsMessage() {
        assertEquals(Optional.of(new SentMessage("C1", TS)),
                adapter.sendText("C1", Optional.empty(), "done").await().indefinitely());
    }

    @Test
    void aThumbGivenOrTakenAwayIsPassedOnAndAnyOtherReactionIsNot() {
        when(orchestrator.react(any())).thenReturn(Uni.createFrom().voidItem());

        adapter.handleReaction(reaction("reaction_added", "tada", TS)).await().indefinitely();
        adapter.handleReaction(reaction("reaction_added", "+1", null)).await().indefinitely();
        verify(orchestrator, never()).react(any());

        adapter.handleReaction(reaction("reaction_added", "+1::skin-tone-3", TS)).await().indefinitely();
        verify(orchestrator).react(new ReplyReaction("slack", "C1", "U1", TS, Optional.of(Rating.HELPFUL),
                Optional.empty()));

        adapter.handleReaction(reaction("reaction_removed", "-1", TS)).await().indefinitely();
        verify(orchestrator).react(new ReplyReaction("slack", "C1", "U1", TS, Optional.empty(),
                Optional.of(Rating.NOT_HELPFUL)));
    }

    private static SlackEvent.InnerEvent reaction(String type, String emoji, String ts) {
        return new SlackEvent.InnerEvent(type, "U1", null, null, null, null, null, emoji,
                new SlackEvent.Item(ts == null ? "file" : "message", ts == null ? null : "C1", ts));
    }

    @Test
    void providerId_isSlack() {
        assertEquals("slack", adapter.providerId());
    }

    @Test
    void supportedFormat_isSlackMarkdown() {
        assertEquals(MessagingFormat.SLACK_MARKDOWN, adapter.supportedFormat());
    }

    @Test
    void mapEvent_mapsFieldsCorrectly() {
        SlackEvent.InnerEvent event = new SlackEvent.InnerEvent(
                "message", "U12345", "hello world", "C98765", "im", null, null);

        MessagingMessage msg = adapter.mapEvent(event);

        assertEquals("slack", msg.providerId());
        assertEquals("C98765", msg.chatId());
        assertEquals("U12345", msg.userId());
        assertEquals("hello world", msg.text());
    }

    @Test
    void mapEvent_nullText_mapsToEmptyString() {
        SlackEvent.InnerEvent event = new SlackEvent.InnerEvent(
                "message", "U12345", null, "C98765", "im", null, null);

        assertEquals("", adapter.mapEvent(event).text());
    }

    @Test
    void send_callsApiClientWithBearerToken() {
        adapter.send("C98765", "hello").await().indefinitely();

        verify(apiClient).postMessage(
                eq("Bearer xoxb-test-token"),
                argThat(req -> "C98765".equals(req.channel())
                        && "hello".equals(req.text())
                        && req.markdown()));
    }

    @Test
    void send_textReplyIsPostedWithoutUnfurling() throws Exception {
        adapter.send("C98765", "see https://example.invalid/?d=secret").await().indefinitely();

        ArgumentCaptor<SlackApiClient.PostMessageRequest> sent = ArgumentCaptor
                .forClass(SlackApiClient.PostMessageRequest.class);
        verify(apiClient).postMessage(eq("Bearer xoxb-test-token"), sent.capture());
        String json = new ObjectMapper().writeValueAsString(sent.getValue());

        assertTrue(json.contains("\"unfurl_links\":false"), json);
        assertTrue(json.contains("\"unfurl_media\":false"), json);
    }

    @Test
    void send_rejectsAnUnsuccessfulResponseEvenWhenTheHttpCallSucceeded() {
        when(apiClient.postMessage(any(), any()))
                .thenReturn(new SlackApiClient.ApiResponse(false, null, "channel_not_found"));

        assertThrows(IllegalStateException.class,
                () -> adapter.send("C123", Optional.of(TS), "done").await().indefinitely());
    }

    @Test
    void send_apiThrows_propagatesToTheCaller() {
        doThrow(new RuntimeException("slack error")).when(apiClient).postMessage(any(), any());

        assertThrows(RuntimeException.class, () -> adapter.send("C98765", "hi").await().indefinitely());
    }

    @Test
    void sendCard_postsTheBlockKitCardWithUnfurlsOffAndReturnsItsTimestamp() {
        MessageCard card = approvalCard();
        when(apiClient.postCard(any(), any())).thenReturn(new SlackApiClient.ApiResponse(true, TS, null));

        assertEquals(Optional.of(TS), adapter.sendCard("C98765", card).await().indefinitely());

        verify(apiClient).postCard(
                eq("Bearer xoxb-test-token"),
                argThat(req -> "C98765".equals(req.channel())
                        && !req.unfurlLinks()
                        && !req.unfurlMedia()
                        && SlackCardBlocks.attachments(card, BRAND).equals(req.attachments())));
    }

    @Test
    void sendCard_whenSlackRefusesTheBlocks_sendsTheTextCardInstead() {
        MessageCard card = approvalCard();
        when(apiClient.postCard(any(), argThat(req -> req != null && !req.attachments().isEmpty())))
                .thenReturn(new SlackApiClient.ApiResponse(false, null, "invalid_blocks"));
        when(apiClient.postCard(any(), argThat(req -> req != null && req.attachments().isEmpty())))
                .thenReturn(new SlackApiClient.ApiResponse(true, "1700000000.000200", null));

        assertEquals(Optional.of("1700000000.000200"), adapter.sendCard("C98765", card).await().indefinitely());

        verify(apiClient).postCard(
                eq("Bearer xoxb-test-token"),
                argThat(req -> req.attachments().isEmpty()
                        && SlackCardBlocks.fallbackText(card).equals(req.text())
                        && !req.unfurlLinks()
                        && !req.unfurlMedia()));
    }

    @Test
    void updateCard_editsTheCardInPlaceWithChatUpdate() {
        MessageCard card = approvalCard();
        when(apiClient.updateCard(any(), any())).thenReturn(new SlackApiClient.ApiResponse(true, TS, null));

        assertEquals(Optional.of(TS), adapter.updateCard("C98765", TS, card).await().indefinitely());

        verify(apiClient).updateCard(
                eq("Bearer xoxb-test-token"),
                argThat(req -> "C98765".equals(req.channel())
                        && TS.equals(req.ts())
                        && SlackCardBlocks.attachments(card, BRAND).equals(req.attachments())));
        verify(apiClient, never()).postCard(any(), any());
    }

    @Test
    void updateCard_whenTheMessageIsGone_postsTheCardAgain() {
        when(apiClient.updateCard(any(), any()))
                .thenReturn(new SlackApiClient.ApiResponse(false, null, "message_not_found"));
        when(apiClient.postCard(any(), any())).thenReturn(new SlackApiClient.ApiResponse(true, "1700000000.000300", null));

        assertEquals(Optional.of("1700000000.000300"),
                adapter.updateCard("C98765", TS, approvalCard()).await().indefinitely());
    }

    private static MessageCard approvalCard() {
        return MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, "Approval needed")
                .line(new OwnedText("Qlawkus wants to run a shell command."))
                .action(new CardAction("Approve", ApprovalCards.approvePayload(ID), "/approve " + ID, CardTone.POSITIVE))
                .action(new CardAction("Deny", ApprovalCards.denyPayload(ID), "/deny " + ID, CardTone.NEGATIVE))
                .build();
    }

    @Test
    void declaresTheCapabilitiesThisAdapterHasToday() {
        ChannelCapabilities expected = ChannelCapabilities.of(40000, Feature.NATIVE_THREADS, Feature.MESSAGE_EDITING);

        assertEquals(expected, adapter.capabilities());
    }

    @Test
    void declaresButtonsOnlyWhenASigningSecretLetsAPressBeVerified() {
        when(config.signingSecret()).thenReturn(Optional.of("secret"));

        assertEquals(ChannelCapabilities.of(40000, Feature.NATIVE_THREADS, Feature.BUTTONS, Feature.MESSAGE_EDITING),
                adapter.capabilities());
    }

    @Test
    void anApprovalCardGetsButtonsOnlyWithASigningSecret() throws Exception {
        when(apiClient.postCard(any(), any())).thenReturn(new SlackApiClient.ApiResponse(true, TS, null));
        ArgumentCaptor<SlackApiClient.CardMessageRequest> sent = ArgumentCaptor.forClass(
                SlackApiClient.CardMessageRequest.class);

        adapter.sendCard("C1", approvalCard()).await().indefinitely();
        when(config.signingSecret()).thenReturn(Optional.of("secret"));
        adapter.sendCard("C1", approvalCard()).await().indefinitely();

        verify(apiClient, times(2)).postCard(any(), sent.capture());
        String without = new ObjectMapper().writeValueAsString(sent.getAllValues().get(0).attachments());
        String with = new ObjectMapper().writeValueAsString(sent.getAllValues().get(1).attachments());
        assertFalse(without.contains("\"actions\""));
        assertTrue(with.contains("\"actions\""));
    }

    @Test
    void aPressOnApproveBecomesTheTypedCommandFromThePresser() {
        when(authService.mayCommand(any())).thenReturn(true);

        adapter.handlePress(press("U1", "C1", ApprovalCards.approvePayload(ID))).await().indefinitely();

        ArgumentCaptor<MessagingMessage> processed = ArgumentCaptor.forClass(MessagingMessage.class);
        verify(orchestrator).process(processed.capture());
        assertEquals("/approve " + ID, processed.getValue().text());
        assertEquals("U1", processed.getValue().userId());
        assertEquals("C1", processed.getValue().chatId());
    }

    @Test
    void aPressFromSomeoneOutsideTheAllowlistIsRefused() {
        when(authService.mayCommand(any())).thenReturn(false);

        adapter.handlePress(press("U9", "C1", ApprovalCards.approvePayload(ID))).await().indefinitely();

        verify(orchestrator, never()).process(any());
    }

    @Test
    void aPressWithAPayloadThisFeatureDidNotCreateIsIgnored() {
        when(authService.mayCommand(any())).thenReturn(true);

        adapter.handlePress(press("U1", "C1", "something-else")).await().indefinitely();
        adapter.handlePress(new SlackInteraction("view_submission", null, null, null)).await().indefinitely();

        verify(orchestrator, never()).process(any());
    }

    private static SlackInteraction press(String user, String channel, String value) {
        return new SlackInteraction("block_actions", new SlackInteraction.User(user),
                new SlackInteraction.Channel(channel), List.of(new SlackInteraction.Action(value, value)));
    }
}
