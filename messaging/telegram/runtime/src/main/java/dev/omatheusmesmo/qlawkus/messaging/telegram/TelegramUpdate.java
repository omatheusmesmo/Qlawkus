package dev.omatheusmesmo.qlawkus.messaging.telegram;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TelegramUpdate(
        @JsonProperty("update_id") long updateId,
        TelegramMessage message,
        @JsonProperty("callback_query") TelegramCallbackQuery callbackQuery,
        @JsonProperty("message_reaction") TelegramMessageReaction messageReaction) {
    public TelegramUpdate(long updateId, TelegramMessage message) {
        this(updateId, message, null, null);
    }

    public TelegramUpdate(long updateId, TelegramMessage message, TelegramCallbackQuery callbackQuery) {
        this(updateId, message, callbackQuery, null);
    }

    /** The reactions {@code user} had on a message and the ones there are now. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramMessageReaction(
            TelegramChat chat,
            @JsonProperty("message_id") long messageId,
            TelegramUser user,
            @JsonProperty("old_reaction") List<TelegramReaction> oldReaction,
            @JsonProperty("new_reaction") List<TelegramReaction> newReaction) {
    }

    /** One reaction; {@code emoji} is {@code null} for a custom one. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramReaction(String type, String emoji) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramCallbackQuery(
            String id,
            TelegramUser from,
            TelegramMessage message,
            String data) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramMessage(
            @JsonProperty("message_id") long messageId,
            TelegramUser from,
            TelegramChat chat,
            String text,
            TelegramVoice voice,
            String caption,
            TelegramDocument document,
            List<TelegramPhoto> photo,
            @JsonProperty("reply_to_message") TelegramReplyTarget replyToMessage,
            @JsonProperty("message_thread_id") Integer messageThreadId,
            @JsonProperty("is_topic_message") Boolean topicMessage) {
        public TelegramMessage(long messageId, TelegramUser from, TelegramChat chat, String text, TelegramVoice voice) {
            this(messageId, from, chat, text, voice, null, null, null, null, null, null);
        }

        public TelegramMessage(long messageId, TelegramUser from, TelegramChat chat, String text, TelegramVoice voice,
                String caption, TelegramDocument document, List<TelegramPhoto> photo) {
            this(messageId, from, chat, text, voice, caption, document, photo, null, null, null);
        }

        public TelegramMessage(long messageId, TelegramUser from, TelegramChat chat, String text, TelegramVoice voice,
                String caption, TelegramDocument document, List<TelegramPhoto> photo,
                TelegramReplyTarget replyToMessage) {
            this(messageId, from, chat, text, voice, caption, document, photo, replyToMessage, null, null);
        }

        boolean hasAttachments() {
            return document != null || photo != null && !photo.isEmpty();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramReplyTarget(
            @JsonProperty("message_id") long messageId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramDocument(
            @JsonProperty("file_id") String fileId,
            @JsonProperty("mime_type") String mimeType,
            @JsonProperty("file_size") Long size) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramPhoto(
            @JsonProperty("file_id") String fileId,
            @JsonProperty("file_size") Long size) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramUser(
            long id,
            @JsonProperty("first_name") String firstName,
            String username) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramChat(
            long id,
            String type) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramVoice(
            @JsonProperty("file_id") String fileId,
            int duration) {
    }
}
