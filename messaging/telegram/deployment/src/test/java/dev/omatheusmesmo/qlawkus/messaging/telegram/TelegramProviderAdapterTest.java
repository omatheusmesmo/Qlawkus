package dev.omatheusmesmo.qlawkus.messaging.telegram;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.net.URI;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.attachment.AttachmentRejected;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.feedback.Rating;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities.Feature;
import dev.omatheusmesmo.qlawkus.messaging.MediaDownloader;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator;
import dev.omatheusmesmo.qlawkus.messaging.SentMessage;
import dev.omatheusmesmo.qlawkus.messaging.feedback.ReplyReaction;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressSink;
import io.smallrye.mutiny.Uni;
import tools.jackson.databind.ObjectMapper;

class TelegramProviderAdapterTest {

    private static final String THUMB_UP = "\uD83D\uDC4D";
    private static final String THUMB_DOWN = "\uD83D\uDC4E";

    private TelegramProviderAdapter adapter;
    private TelegramBotClient botClient;
    private TelegramConfig config;
    private MessagingOrchestrator orchestrator;
    private MediaDownloader downloader;

    @BeforeEach
    void setUp() {
        botClient = Mockito.mock(TelegramBotClient.class);
        config = Mockito.mock(TelegramConfig.class);
        orchestrator = Mockito.mock(MessagingOrchestrator.class);
        downloader = Mockito.mock(MediaDownloader.class);

        adapter = new TelegramProviderAdapter(config, botClient, orchestrator, null, downloader, null);

        when(botClient.sendMessage(any(), any())).thenReturn(
                new TelegramBotClient.SendMessageResponse(true, new TelegramBotClient.SentMessage(1L)));
        when(config.botToken()).thenReturn(Optional.of("123:token"));
        when(orchestrator.process(any())).thenReturn(Uni.createFrom().voidItem());
    }

    @Test
    void aSentTextNamesItsMessage() {
        assertEquals(Optional.of(new SentMessage("42", "1")),
                adapter.sendText("42", Optional.empty(), "done").await().indefinitely());
    }

    @Test
    void onlyAChangeOfTheThumbIsPassedOn() {
        when(orchestrator.react(any())).thenReturn(Uni.createFrom().voidItem());

        adapter.handleReaction(reaction(List.of(), List.of("\uD83C\uDF89"))).await().indefinitely();
        adapter.handleReaction(reaction(List.of(THUMB_UP), List.of(THUMB_UP, "\uD83C\uDF89"))).await().indefinitely();
        verify(orchestrator, never()).react(any());

        adapter.handleReaction(reaction(List.of(THUMB_UP), List.of(THUMB_DOWN))).await().indefinitely();
        verify(orchestrator).react(new ReplyReaction("telegram", "42", "7", "991", Optional.of(Rating.NOT_HELPFUL),
                Optional.of(Rating.HELPFUL)));

        adapter.handleReaction(reaction(List.of(THUMB_DOWN), List.of())).await().indefinitely();
        verify(orchestrator).react(new ReplyReaction("telegram", "42", "7", "991", Optional.empty(),
                Optional.of(Rating.NOT_HELPFUL)));
    }

    @Test
    void aReactionInTheNameOfAChannelHasNoUserAndIsLeftAlone() {
        adapter.handleReaction(new TelegramUpdate(1L, null, null, new TelegramUpdate.TelegramMessageReaction(
                new TelegramUpdate.TelegramChat(42L, "supergroup"), 991L, null, List.of(),
                List.of(new TelegramUpdate.TelegramReaction("emoji", THUMB_UP))))).await().indefinitely();

        verifyNoInteractions(orchestrator);
    }

    private static TelegramUpdate reaction(List<String> before, List<String> now) {
        return new TelegramUpdate(1L, null, null, new TelegramUpdate.TelegramMessageReaction(
                new TelegramUpdate.TelegramChat(42L, "private"), 991L, new TelegramUpdate.TelegramUser(7L, "Owner", null),
                reactions(before), reactions(now)));
    }

    private static List<TelegramUpdate.TelegramReaction> reactions(List<String> emojis) {
        return emojis.stream().map(emoji -> new TelegramUpdate.TelegramReaction("emoji", emoji)).toList();
    }

    @Test
    void providerId_isTelegram() {
        assertEquals("telegram", adapter.providerId());
    }

    @Test
    void supportedFormat_isTelegramMarkdownV2() {
        assertEquals(MessagingFormat.TELEGRAM_MARKDOWN_V2, adapter.supportedFormat());
    }

    @Test
    void mapUpdate_mapsFieldsCorrectly() {
        TelegramUpdate update = new TelegramUpdate(1L, new TelegramUpdate.TelegramMessage(
                10L,
                new TelegramUpdate.TelegramUser(42L, "Alice", "alice"),
                new TelegramUpdate.TelegramChat(42L, "private"),
                "hello",
                null));

        MessagingMessage msg = adapter.mapUpdate(update);

        assertEquals("telegram", msg.providerId());
        assertEquals("42", msg.chatId());
        assertEquals("42", msg.userId());
        assertEquals("hello", msg.text());
        assertTrue(msg.audio().isEmpty());
    }

    @Test
    void mapUpdate_nullText_mapsToEmptyString() {
        TelegramUpdate update = new TelegramUpdate(1L, new TelegramUpdate.TelegramMessage(
                10L,
                new TelegramUpdate.TelegramUser(1L, "Bob", "bob"),
                new TelegramUpdate.TelegramChat(1L, "private"),
                null,
                new TelegramUpdate.TelegramVoice("file-id", 5)));

        MessagingMessage msg = adapter.mapUpdate(update);
        assertEquals("", msg.text());
    }

    @Test
    void mapUpdate_voiceNote_downloadsAndSetsAudio() {
        when(config.apiBaseUrl()).thenReturn("https://api.telegram.org");
        when(botClient.getFile("123:token", "file-id")).thenReturn(
                new TelegramBotClient.GetFileResponse(true,
                        new TelegramBotClient.FileResult("voice/file_1.oga")));
        when(downloader.download("https://api.telegram.org/file/bot123:token/voice/file_1.oga"))
                .thenReturn(new byte[] { 9, 8, 7 });

        TelegramUpdate update = new TelegramUpdate(1L, new TelegramUpdate.TelegramMessage(
                10L,
                new TelegramUpdate.TelegramUser(42L, "Alice", "alice"),
                new TelegramUpdate.TelegramChat(42L, "private"),
                null,
                new TelegramUpdate.TelegramVoice("file-id", 5)));

        MessagingMessage msg = adapter.mapUpdate(update);

        assertTrue(msg.audio().isPresent());
        assertArrayEquals(new byte[] { 9, 8, 7 }, msg.audio().get());
    }

    @Test
    void mapsDocumentCaptionAndDefersGetFileUntilIngestion() {
        when(config.apiBaseUrl()).thenReturn("https://api.telegram.org");
        when(botClient.getFile("123:token", "file-id")).thenReturn(new TelegramBotClient.GetFileResponse(true,
                new TelegramBotClient.FileResult("documents/file_1.pdf")));
        when(downloader.downloadAttachment(URI.create("https://api.telegram.org/file/bot123:token/documents/file_1.pdf")))
                .thenReturn(new byte[] { 1, 2, 3 });
        var update = new TelegramUpdate(1L, new TelegramUpdate.TelegramMessage(10L,
                new TelegramUpdate.TelegramUser(42L, "Alice", "alice"),
                new TelegramUpdate.TelegramChat(42L, "private"), null, null, "Summarize the PDF",
                new TelegramUpdate.TelegramDocument("file-id", "application/pdf", 3L), null));

        MessagingMessage message = adapter.mapUpdate(update);

        assertEquals("Summarize the PDF", message.text());
        verifyNoInteractions(botClient, downloader);
        assertEquals("application/pdf", message.attachments().getFirst().mediaType());
        assertArrayEquals(new byte[] { 1, 2, 3 }, message.attachments().getFirst().read());
    }

    @Test
    void rejectsPathsOutsideTheTelegramFileRoute() {
        when(botClient.getFile("123:token", "unsafe")).thenReturn(new TelegramBotClient.GetFileResponse(true,
                new TelegramBotClient.FileResult("documents/../../unexpected")));
        var update = new TelegramUpdate(1L, new TelegramUpdate.TelegramMessage(10L,
                new TelegramUpdate.TelegramUser(42L, "Alice", "alice"),
                new TelegramUpdate.TelegramChat(42L, "private"), null, null, null, null,
                List.of(new TelegramUpdate.TelegramPhoto("unsafe", 9L))));

        var attachment = adapter.mapUpdate(update).attachments().getFirst();

        assertEquals("image/jpeg", attachment.mediaType());
        assertThrows(AttachmentRejected.class, attachment::read);
        verifyNoInteractions(downloader);
    }

    @Test
    void send_invalidThreadIdPostsToTheMainChat() {
        when(botClient.sendMessage(eq("123:token"), any())).thenReturn(
                new TelegramBotClient.SendMessageResponse(true, new TelegramBotClient.SentMessage(1L)));

        adapter.send("chat-1", Optional.of("not-a-topic"), "hello").await().indefinitely();

        verify(botClient).sendMessage(eq("123:token"), argThat(req -> req.messageThreadId() == null));
    }

    @Test
    void send_callsBotClientWithTokenAndMarkdownV2() {
        adapter.send("chat-1", "hello world").await().indefinitely();

        verify(botClient).sendMessage(
                eq("123:token"),
                argThat(req -> req.chatId().equals("chat-1")
                        && req.text().equals("hello world")
                        && "MarkdownV2".equals(req.parseMode())));
    }

    @Test
    void send_textReplyDisablesLinkPreviews() {
        adapter.send("chat-1", "see https://example.invalid/?d=secret").await().indefinitely();

        verify(botClient).sendMessage(eq("123:token"), argThat(TelegramProviderAdapterTest::previewsDisabled));
    }

    @Test
    void progressSink_postAndEditDisableLinkPreviews() {
        when(botClient.sendMessage(any(), any())).thenReturn(
                new TelegramBotClient.SendMessageResponse(true, new TelegramBotClient.SentMessage(42L)));
        ToolProgressSink sink = adapter.progressSink().orElseThrow();

        String messageId = sink.post("chat-1", "working on https://example.invalid/");
        sink.edit("chat-1", messageId, "done with https://example.invalid/");

        verify(botClient).sendMessage(eq("123:token"), argThat(TelegramProviderAdapterTest::previewsDisabled));
        verify(botClient).editMessageText(eq("123:token"), argThat(req -> req.messageId() == 42L
                && req.linkPreviewOptions() != null && req.linkPreviewOptions().disabled()));
    }

    @Test
    void requestsWithoutExplicitOptions_defaultToNoLinkPreview() {
        assertTrue(new TelegramBotClient.SendMessageRequest("c", "t", null).linkPreviewOptions().disabled());
        assertTrue(new TelegramBotClient.SendMessageRequest("c", "t", null, null, null, null).linkPreviewOptions()
                .disabled());
        assertTrue(new TelegramBotClient.EditMessageTextRequest("c", 1L, "t").linkPreviewOptions().disabled());
        assertTrue(new TelegramBotClient.EditMessageTextRequest("c", 1L, "t", null, null).linkPreviewOptions().disabled());
    }

    @Test
    void serializedRequestsCarryDisabledLinkPreviews() throws Exception {
        ObjectMapper json = new ObjectMapper();

        String send = json.writeValueAsString(new TelegramBotClient.SendMessageRequest("c", "t", "MarkdownV2"));
        String edit = json.writeValueAsString(new TelegramBotClient.EditMessageTextRequest("c", 1L, "t"));

        assertTrue(send.contains("\"link_preview_options\":{\"is_disabled\":true}"), send);
        assertTrue(edit.contains("\"link_preview_options\":{\"is_disabled\":true}"), edit);
    }

    private static boolean previewsDisabled(TelegramBotClient.SendMessageRequest req) {
        return req.linkPreviewOptions() != null && req.linkPreviewOptions().disabled();
    }

    @Test
    void sendCard_rejectedPlainTextFallbackFailsDelivery() {
        var card = MessageCard.builder(CardKind.NOTICE, CardState.DONE, "Finished").build();
        when(botClient.sendMessage(any(), any())).thenReturn(new TelegramBotClient.SendMessageResponse(false, null));

        assertThrows(IllegalStateException.class, () -> adapter.sendCard("chat-1", card).await().indefinitely());
        verify(botClient).sendMessage(any(), argThat(request -> request.parseMode() == null));
    }

    @Test
    void send_rejectedTextCannotCompleteSuccessfully() {
        when(botClient.sendMessage(any(), any())).thenReturn(new TelegramBotClient.SendMessageResponse(false, null));

        assertThrows(IllegalStateException.class, () -> adapter.send("chat-1", "hello").await().indefinitely());
    }

    @Test
    void send_botClientThrows_propagatesToTheCaller() {
        doThrow(new RuntimeException("network error")).when(botClient).sendMessage(any(), any());

        assertThrows(RuntimeException.class, () -> adapter.send("chat-1", "hello").await().indefinitely());
    }

    @Test
    void receive_delegatesToOrchestrator() {
        MessagingMessage msg = MessagingMessage.text("telegram", "chat-1", "user-1", "hello");
        adapter.receive(msg).await().indefinitely();

        verify(orchestrator).process(msg);
    }

    @Test
    void declaresTheCapabilitiesThisAdapterHasToday() {
        ChannelCapabilities expected = ChannelCapabilities.of(4096, Feature.BUTTONS, Feature.PERMISSION_BUTTONS,
                Feature.COMMAND_MENU, Feature.MESSAGE_EDITING);

        assertEquals(expected, adapter.capabilities());
    }
}
