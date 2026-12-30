package dev.omatheusmesmo.qlawkus.messaging.telegram;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.jboss.resteasy.reactive.client.api.ClientMultipartForm;

import dev.omatheusmesmo.qlawkus.attachment.AttachmentRejected;
import dev.omatheusmesmo.qlawkus.attachment.ChatAttachment;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.feedback.Rating;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities.Feature;
import dev.omatheusmesmo.qlawkus.messaging.DeliveryProblems;
import dev.omatheusmesmo.qlawkus.messaging.MediaDownloader;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator;
import dev.omatheusmesmo.qlawkus.messaging.MessagingProvider;
import dev.omatheusmesmo.qlawkus.messaging.MessagingResponse;
import dev.omatheusmesmo.qlawkus.messaging.SentMessage;
import dev.omatheusmesmo.qlawkus.messaging.TurnOutcome;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalCallbacks;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.card.CardTextRenderer;
import dev.omatheusmesmo.qlawkus.messaging.crew.CrewQuestionCallbacks;
import dev.omatheusmesmo.qlawkus.messaging.feedback.ReplyReaction;
import dev.omatheusmesmo.qlawkus.messaging.permission.PermissionCallbacks;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressSink;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolTrace;
import dev.omatheusmesmo.qlawkus.messaging.session.NativeThreadSessionSupport;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionCallbacks;
import dev.omatheusmesmo.qlawkus.messaging.tts.VoiceAudio;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import io.smallrye.mutiny.subscription.Cancellable;
import io.vertx.core.buffer.Buffer;

@ApplicationScoped
public class TelegramProviderAdapter implements MessagingProvider {

    static final String ACKNOWLEDGED_REACTION = "\uD83D\uDC40";
    static final String WRITING_REACTION = "\u270D";
    static final String DONE_REACTION = "\uD83D\uDC4C";
    private static final String MARKDOWN_V2 = "MarkdownV2";
    private static final TelegramBotClient.LinkPreviewOptions NO_LINK_PREVIEW = new TelegramBotClient.LinkPreviewOptions(true);

    private final TelegramConfig config;
    private final TelegramBotClient botClient;
    private final MessagingOrchestrator orchestrator;
    private final MessagingAuthService authService;
    private final MediaDownloader mediaDownloader;
    private final TelegramSessionTopics sessionTopics;

    Duration reactionDelay = Duration.ofSeconds(10);

    @Inject
    public TelegramProviderAdapter(TelegramConfig config, @RestClient TelegramBotClient botClient,
            MessagingOrchestrator orchestrator, MessagingAuthService authService, MediaDownloader mediaDownloader,
            TelegramSessionTopics sessionTopics) {
        this.config = config;
        this.botClient = botClient;
        this.orchestrator = orchestrator;
        this.authService = authService;
        this.mediaDownloader = mediaDownloader;
        this.sessionTopics = sessionTopics;
    }

    @Override
    public String providerId() {
        return "telegram";
    }

    @Override
    public ChannelCapabilities capabilities() {
        if (config.topicsEnabled()) {
            return ChannelCapabilities.of(4096, Feature.BUTTONS, Feature.PERMISSION_BUTTONS, Feature.COMMAND_MENU,
                    Feature.MESSAGE_EDITING, Feature.TOPICS);
        }
        return ChannelCapabilities.of(4096, Feature.BUTTONS, Feature.PERMISSION_BUTTONS, Feature.COMMAND_MENU,
                Feature.MESSAGE_EDITING);
    }

    @Override
    public Optional<NativeThreadSessionSupport> nativeThreadSessions() {
        return config.topicsEnabled() ? Optional.of(sessionTopics) : Optional.empty();
    }

    @Override
    public MessagingFormat supportedFormat() {
        return MessagingFormat.TELEGRAM_MARKDOWN_V2;
    }

    @Override
    public Uni<MessagingResponse> receive(MessagingMessage message) {
        return whileTyping(message.chatId(), orchestrator.process(message))
                .replaceWith(new MessagingResponse(message.chatId(), ""));
    }

    private <T> Uni<T> whileTyping(String chatId, Uni<T> turn) {
        Cancellable typing = startTypingIndicator(chatId);
        return turn.onTermination().invoke(typing::cancel);
    }

    private Cancellable startTypingIndicator(String chatId) {
        Optional<String> token = botToken();
        if (token.isEmpty()) {
            return () -> {
            };
        }
        sendChatAction(token.get(), chatId);
        return Multi.createFrom().ticks().every(Duration.ofSeconds(4))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .onItem().invoke(tick -> sendChatAction(token.get(), chatId))
                .subscribe().with(ignored -> {
                }, error -> {
                });
    }

    private void sendChatAction(String token, String chatId) {
        try {
            botClient.sendChatAction(token, new TelegramBotClient.SendChatActionRequest(chatId, "typing"));
        } catch (Exception e) {
            Log.debugf("Telegram: sendChatAction failed chatId=%s: %s", chatId, e.getMessage());
        }
    }

    @Override
    public Uni<Void> send(String chatId, String text) {
        return send(chatId, Optional.empty(), text);
    }

    @Override
    public Uni<Void> send(String chatId, Optional<String> threadId, String text) {
        return sendText(chatId, threadId, text).replaceWithVoid();
    }

    @Override
    public Uni<Optional<SentMessage>> sendText(String chatId, Optional<String> threadId, String text) {
        Optional<String> token = botToken();
        if (token.isEmpty()) {
            return Uni.createFrom().failure(new IllegalStateException("Telegram bot-token not configured"));
        }
        return Uni.createFrom()
                .item(() -> postMessage(token.get(), chatId, threadId, text, MARKDOWN_V2, null))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .map(id -> Optional.of(new SentMessage(chatId, String.valueOf(id))));
    }

    @Override
    public Uni<Void> sendFile(String chatId, String filename, String mediaType, byte[] bytes) {
        return sendFile(chatId, Optional.empty(), filename, mediaType, bytes);
    }

    @Override
    public Uni<Void> sendFile(String chatId, Optional<String> threadId, String filename, String mediaType, byte[] bytes) {
        Optional<String> token = botToken();
        if (token.isEmpty()) {
            return Uni.createFrom().failure(new IllegalStateException("Telegram bot-token not configured"));
        }
        var form = ClientMultipartForm.create()
                .attribute("chat_id", chatId, null)
                .binaryFileUpload("document", filename, Buffer.buffer(bytes), mediaType);
        threadId.ifPresent(id -> form.attribute("message_thread_id", id, null));
        return botClient.sendDocument(token.get(), form)
                .onItem().invoke(response -> {
                    if (response == null || !response.ok() || response.result() == null) {
                        throw new IllegalStateException("Telegram did not acknowledge the document");
                    }
                }).replaceWithVoid();
    }

    @Override
    public Uni<Void> sendVoice(String chatId, byte[] audio, String filename, String fallbackText) {
        Optional<String> token = botToken();
        if (token.isEmpty()) {
            return send(chatId, fallbackText);
        }
        var form = ClientMultipartForm.create()
                .attribute("chat_id", chatId, null)
                .binaryFileUpload("audio", filename, Buffer.buffer(audio), VoiceAudio.mediaType(audio));
        return botClient.sendAudio(token.get(), form)
                .onItem().invoke(response -> {
                    if (response == null || !response.ok() || response.result() == null) {
                        throw new IllegalStateException("Telegram did not acknowledge the audio message");
                    }
                })
                .replaceWithVoid();
    }

    @Override
    public Uni<Optional<String>> sendCard(String chatId, MessageCard card) {
        return sendCard(chatId, Optional.empty(), card);
    }

    @Override
    public Uni<Optional<String>> sendCard(String chatId, Optional<String> threadId, MessageCard card) {
        Optional<String> token = botToken();
        if (token.isEmpty()) {
            return sendCardText(chatId, threadId, card);
        }
        return Uni.createFrom()
                .item(() -> Optional.of(String.valueOf(postCard(token.get(), chatId, threadId, card))))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .onFailure().recoverWithUni(failure -> {
                    Log.warnf("Telegram: card could not be drawn natively, sending it as text: %s",
                            DeliveryProblems.explain("telegram", failure));
                    return sendCardText(chatId, threadId, card);
                });
    }

    @Override
    public Uni<Optional<String>> updateCard(String chatId, String messageRef, MessageCard card) {
        Optional<String> token = botToken();
        if (token.isEmpty()) {
            return sendCard(chatId, card);
        }
        return Uni.createFrom()
                .item(() -> {
                    editCard(token.get(), chatId, Long.parseLong(messageRef), card);
                    return Optional.of(messageRef);
                })
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .onFailure().recoverWithUni(failure -> {
                    Log.warnf("Telegram: card could not be edited, sending it again: %s",
                            DeliveryProblems.explain("telegram", failure));
                    return sendCard(chatId, card);
                });
    }

    private long postCard(String token, String chatId, Optional<String> threadId, MessageCard card) {
        TelegramBotClient.InlineKeyboardMarkup keyboard = card.actions().isEmpty() ? null : TelegramCardRenderer.keyboard(card);
        return postMessage(token, chatId, threadId, TelegramCardRenderer.render(card), MARKDOWN_V2, keyboard);
    }

    private long postMessage(String token, String chatId, Optional<String> threadId, String text,
            String parseMode, TelegramBotClient.InlineKeyboardMarkup keyboard) {
        var response = botClient.sendMessage(token, new TelegramBotClient.SendMessageRequest(chatId, text,
                parseMode, keyboard, NO_LINK_PREVIEW, messageThreadIdFor(chatId, threadId)));
        if (response == null || !response.ok() || response.result() == null) {
            throw new IllegalStateException("Telegram did not acknowledge the message");
        }
        return response.result().messageId();
    }

    private Long messageThreadIdFor(String chatId, Optional<String> threadId) {
        return threadId.flatMap(value -> {
            try {
                return Optional.of(Long.parseLong(value));
            } catch (NumberFormatException invalid) {
                Log.warnf("Telegram: invalid message_thread_id=%s chatId=%s, sending to main chat", value, chatId);
                return Optional.empty();
            }
        }).orElse(null);
    }

    private void editCard(String token, String chatId, long messageId, MessageCard card) {
        botClient.editMessageText(token, new TelegramBotClient.EditMessageTextRequest(chatId, messageId,
                TelegramCardRenderer.render(card), MARKDOWN_V2, NO_LINK_PREVIEW));
        replaceKeyboard(token, chatId, messageId, card);
    }

    /**
     * Sets the card's keyboard after its text was edited. Telegram answers 400 when the keyboard is the one the
     * message already has, which is every edit of a card that never had buttons; the text edit is what mattered,
     * so that answer must not send the card again as a new message.
     */
    private void replaceKeyboard(String token, String chatId, long messageId, MessageCard card) {
        try {
            botClient.editMessageReplyMarkup(token, new TelegramBotClient.EditMessageReplyMarkupRequest(chatId,
                    messageId, TelegramCardRenderer.keyboard(card)));
        } catch (WebApplicationException failure) {
            if (failure.getResponse().getStatus() != Response.Status.BAD_REQUEST.getStatusCode()) {
                throw failure;
            }
            Log.debugf("Telegram: keyboard of message %d left as it was", messageId);
        }
    }

    private Uni<Optional<String>> sendCardText(String chatId, Optional<String> threadId, MessageCard card) {
        Optional<String> token = botToken();
        if (token.isEmpty()) {
            return Uni.createFrom().failure(new IllegalStateException("Telegram bot-token not configured"));
        }
        return Uni.createFrom()
                .item(() -> {
                    long id = postMessage(token.get(), chatId, threadId,
                            CardTextRenderer.render(card, MessagingFormat.PLAIN_TEXT), null, null);
                    return Optional.of(String.valueOf(id));
                })
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    /**
     * Handles a pressed inline button. The press is turned into the typed {@code /approve} or {@code /deny}
     * command from the user who pressed it and handed to the orchestrator, which applies the allowlist, so a
     * press by anyone but the owner decides nothing and leaves the buttons in place.
     */
    public Uni<Void> handleCallback(TelegramUpdate update) {
        TelegramUpdate.TelegramCallbackQuery press = update.callbackQuery();
        Optional<String> token = botToken();
        if (press == null || token.isEmpty()) {
            return Uni.createFrom().voidItem();
        }
        TelegramUpdate.TelegramMessage origin = press.message();
        boolean validOrigin = origin != null && origin.chat() != null && press.from() != null;
        Optional<MessagingMessage> nonPermissionCommand = validOrigin
                ? ApprovalCallbacks.toCommand("telegram", String.valueOf(origin.chat().id()),
                        String.valueOf(press.from().id()), press.data())
                        .or(() -> CrewQuestionCallbacks.toCommand("telegram", String.valueOf(origin.chat().id()),
                                String.valueOf(press.from().id()), press.data()))
                : Optional.empty();
        Optional<MessagingMessage> command = nonPermissionCommand
                .or(() -> validOrigin
                        ? SessionCallbacks.toCommand("telegram", String.valueOf(origin.chat().id()),
                                String.valueOf(press.from().id()), press.data())
                        : Optional.empty())
                .or(() -> validOrigin
                        ? PermissionCallbacks.toCommand("telegram", String.valueOf(origin.chat().id()),
                                String.valueOf(press.from().id()), press.data())
                        : Optional.empty());
        if (command.isEmpty()) {
            return Uni.createFrom().item(() -> acknowledge(token.get(), press.id()))
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool()).replaceWithVoid();
        }
        String topicId = topicId(origin);
        MessagingMessage message = topicId == null ? command.get() : command.get().inTelegramTopic(topicId, "");
        if (!authService.mayCommand(message)) {
            Log.warnf("Telegram: approval button press rejected userId=%s reason=allowlist", message.userId());
            return Uni.createFrom().item(() -> acknowledge(token.get(), press.id()))
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool()).replaceWithVoid();
        }
        return orchestrator.process(message)
                .onItem().invoke(ignored -> {
                    if (nonPermissionCommand.isPresent()) {
                        removeButtons(token.get(), message.chatId(), origin.messageId());
                    }
                })
                .onFailure().invoke(failure -> Log.errorf(failure, "Telegram: approval button press failed userId=%s",
                        message.userId()))
                .onFailure().recoverWithNull()
                .invoke(() -> acknowledge(token.get(), press.id()))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .replaceWithVoid();
    }

    /**
     * Passes on a change of the thumb someone has on a message. Telegram sends every reaction the user had and has now, so
     * a change of another emoji is not a new rating. A reaction made in the name of a channel has no user and is ignored.
     */
    public Uni<Void> handleReaction(TelegramUpdate update) {
        TelegramUpdate.TelegramMessageReaction change = update.messageReaction();
        if (change == null || change.chat() == null || change.user() == null) {
            return Uni.createFrom().voidItem();
        }
        Optional<Rating> before = ratingIn(change.oldReaction());
        Optional<Rating> now = ratingIn(change.newReaction());
        return before.equals(now)
                ? Uni.createFrom().voidItem()
                : orchestrator.react(new ReplyReaction(providerId(), String.valueOf(change.chat().id()),
                        String.valueOf(change.user().id()), String.valueOf(change.messageId()), now, before));
    }

    private static Optional<Rating> ratingIn(List<TelegramUpdate.TelegramReaction> reactions) {
        return reactions == null
                ? Optional.empty()
                : reactions.stream().flatMap(reaction -> ReplyReaction.ratingOf(reaction.emoji()).stream()).findFirst();
    }

    private Object acknowledge(String token, String callbackQueryId) {
        try {
            botClient.answerCallbackQuery(token, new TelegramBotClient.AnswerCallbackQueryRequest(callbackQueryId, null));
        } catch (RuntimeException failure) {
            Log.debugf("Telegram: answerCallbackQuery failed: %s", failure.getMessage());
        }
        return null;
    }

    private void removeButtons(String token, String chatId, long messageId) {
        try {
            botClient.editMessageReplyMarkup(token, new TelegramBotClient.EditMessageReplyMarkupRequest(chatId,
                    messageId, new TelegramBotClient.InlineKeyboardMarkup(List.of())));
        } catch (RuntimeException failure) {
            Log.debugf("Telegram: removing approval buttons failed: %s", failure.getMessage());
        }
    }

    /**
     * Receives an update from the poller or the webhook. The owner's message gets the acknowledgement reaction when
     * the turn starts and, when the reply was sent, the done reaction, which stays on the message. A turn the agent
     * failed, an ignored message and a reply that could not be delivered lose the reaction instead. A turn still
     * running after {@link #reactionDelay} shows the writing reaction in between.
     */
    public Uni<MessagingResponse> receiveUpdate(TelegramUpdate update) {
        MessagingMessage message = mapUpdate(update);
        Optional<String> token = botToken();
        if (token.isEmpty()) {
            return receive(message);
        }
        String chatId = message.chatId();
        TurnReactions reactions = new TurnReactions(token.get(), chatId, update.message().messageId());
        scheduleWritingReaction(reactions);
        reactions.acknowledge();
        return whileTyping(chatId, orchestrator.answer(message))
                .onTermination().call((outcome, failure, cancelled) -> Uni.createFrom().voidItem()
                        .invoke(() -> reactions.finish(outcome))
                        .runSubscriptionOn(Infrastructure.getDefaultWorkerPool()))
                .replaceWith(new MessagingResponse(chatId, ""));
    }

    private void scheduleWritingReaction(TurnReactions reactions) {
        Uni.createFrom().voidItem()
                .onItem().delayIt().by(reactionDelay)
                .emitOn(Infrastructure.getDefaultWorkerPool())
                .subscribe().with(ignored -> reactions.writing());
    }

    /**
     * The reactions of one turn. The writing delay is never cancelled and fires on the worker pool, possibly while the
     * turn ends, so both go through this lock and a writing tick after the final reaction is dropped.
     */
    private final class TurnReactions {

        private final String token;
        private final String chatId;
        private final long messageId;
        private boolean finished;

        TurnReactions(String token, String chatId, long messageId) {
            this.token = token;
            this.chatId = chatId;
            this.messageId = messageId;
        }

        void acknowledge() {
            setReaction(token, chatId, messageId, ACKNOWLEDGED_REACTION);
        }

        synchronized void writing() {
            if (!finished) {
                setReaction(token, chatId, messageId, WRITING_REACTION);
            }
        }

        synchronized void finish(TurnOutcome outcome) {
            finished = true;
            setReaction(token, chatId, messageId, outcome == TurnOutcome.ANSWERED ? DONE_REACTION : null);
        }
    }

    private void setReaction(String token, String chatId, long messageId, String emoji) {
        List<TelegramBotClient.ReactionType> reaction = emoji == null
                ? List.of()
                : List.of(TelegramBotClient.ReactionType.ofEmoji(emoji));
        try {
            botClient.setMessageReaction(token,
                    new TelegramBotClient.SetMessageReactionRequest(chatId, messageId, reaction));
        } catch (RuntimeException failure) {
            Log.debugf("Telegram: setMessageReaction failed chatId=%s: %s", chatId, failure.getMessage());
        }
    }

    @Override
    public Optional<ToolProgressSink> progressSink() {
        return botToken().map(token -> new TelegramProgressSink(botClient, token));
    }

    private Optional<String> botToken() {
        return config.botToken().filter(token -> !token.isBlank());
    }

    private record TelegramProgressSink(TelegramBotClient botClient, String token) implements ToolProgressSink {

        @Override
        public String post(String chatId, String text) {
            TelegramBotClient.SendMessageResponse response = botClient.sendMessage(token,
                    new TelegramBotClient.SendMessageRequest(chatId, text, null));
            if (response == null || response.result() == null) {
                throw new IllegalStateException("Telegram sendMessage returned no message");
            }
            return String.valueOf(response.result().messageId());
        }

        @Override
        public void edit(String chatId, String messageId, String text) {
            botClient.editMessageText(token,
                    new TelegramBotClient.EditMessageTextRequest(chatId, Long.parseLong(messageId), text));
        }

        @Override
        public void editSummary(String chatId, String messageId, String summary, ToolTrace trace) {
            try {
                botClient.editMessageText(token, new TelegramBotClient.EditMessageTextRequest(chatId,
                        Long.parseLong(messageId), TelegramToolTrace.render(summary, trace), MARKDOWN_V2, null));
            } catch (RuntimeException refused) {
                Log.debugf("Telegram: the tool trace was refused for chatId=%s, sending the summary alone: %s",
                        chatId, refused.getMessage());
                edit(chatId, messageId, summary);
            }
        }

        @Override
        public void delete(String chatId, String messageId) {
            botClient.deleteMessage(token,
                    new TelegramBotClient.DeleteMessageRequest(chatId, Long.parseLong(messageId)));
        }
    }

    public MessagingMessage mapUpdate(TelegramUpdate update) {
        TelegramUpdate.TelegramMessage msg = update.message();
        String userId = String.valueOf(msg.from().id());
        String chatId = String.valueOf(msg.chat().id());
        String text = msg.text() != null ? msg.text() : "";
        var attachments = mapAttachments(msg);
        if (!attachments.isEmpty() && msg.caption() != null)
            text = msg.caption();
        String replyToMessageId = msg.replyToMessage() == null
                ? null
                : String.valueOf(msg.replyToMessage().messageId());
        MessagingMessage mapped = new MessagingMessage("telegram", chatId, userId, text, extractVoice(msg), attachments)
                .withReplyTo(replyToMessageId);
        String topicId = topicId(msg);
        if (topicId != null) {
            String context = config.topicsEnabled() ? sessionTopics.contextForTopic(chatId, topicId) : "";
            return mapped.inTelegramTopic(topicId, context);
        }
        return mapped;
    }

    private static String topicId(TelegramUpdate.TelegramMessage message) {
        return Boolean.TRUE.equals(message.topicMessage()) && message.messageThreadId() != null
                ? String.valueOf(message.messageThreadId())
                : null;
    }

    private List<ChatAttachment> mapAttachments(TelegramUpdate.TelegramMessage message) {
        if (message.document() != null) {
            var document = message.document();
            return List.of(new ChatAttachment(document.mimeType(), document.size(), () -> fetchAttachment(document.fileId())));
        }
        if (message.photo() == null || message.photo().isEmpty())
            return List.of();
        // Telegram lists the available renditions in size order. Keep the largest that could fit.
        for (var photo : message.photo().reversed()) {
            if (photo.size() == null || photo.size() <= ChatAttachment.MAX_BYTES) {
                return List.of(new ChatAttachment("image/jpeg", photo.size(), () -> fetchAttachment(photo.fileId())));
            }
        }
        var photo = message.photo().getFirst();
        return List.of(new ChatAttachment("image/jpeg", photo.size(), () -> fetchAttachment(photo.fileId())));
    }

    private byte[] fetchAttachment(String fileId) {
        String token = botToken().orElseThrow(() -> new AttachmentRejected("Telegram attachment download is unavailable."));
        if (fileId == null || !fileId.matches("[a-zA-Z0-9_-]{1,512}")) {
            throw new AttachmentRejected("Invalid Telegram attachment ID.");
        }
        TelegramBotClient.GetFileResponse file;
        try {
            file = botClient.getFile(token, fileId);
        } catch (RuntimeException unavailable) {
            throw new AttachmentRejected("Could not locate the Telegram attachment.");
        }
        String path = file == null || file.result() == null ? null : file.result().filePath();
        if (path == null || !path.matches("[a-zA-Z0-9_-][a-zA-Z0-9_./-]*") || path.contains("..")) {
            throw new AttachmentRejected("Telegram returned an invalid attachment path.");
        }
        return mediaDownloader.downloadAttachment(URI.create(config.apiBaseUrl() + "/file/bot" + token + "/" + path));
    }

    private Optional<byte[]> extractVoice(TelegramUpdate.TelegramMessage msg) {
        if (msg.voice() == null) {
            return Optional.empty();
        }
        Optional<String> token = botToken();
        if (token.isEmpty()) {
            Log.warnf("Telegram: voice note received but bot-token not configured");
            return Optional.empty();
        }
        try {
            TelegramBotClient.GetFileResponse file = botClient.getFile(token.get(), msg.voice().fileId());
            if (file == null || file.result() == null || file.result().filePath() == null) {
                Log.warnf("Telegram: getFile returned no file_path for voice note");
                return Optional.empty();
            }
            String url = config.apiBaseUrl() + "/file/bot" + token.get() + "/" + file.result().filePath();
            return Optional.of(mediaDownloader.download(url));
        } catch (Exception e) {
            Log.errorf("Telegram: failed to fetch voice note exception=%s", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
