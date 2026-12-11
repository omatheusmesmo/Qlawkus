package dev.omatheusmesmo.qlawkus.messaging;

import dev.omatheusmesmo.qlawkus.attachment.ChatAttachment;
import java.util.List;
import java.util.Optional;

/**
 * One owner message from a channel. {@code chatId} is the chat the message belongs to: the allowlist, the
 * owner's last chat and the tool-progress setting key on it. {@code replyChatId} is where the answer goes, which
 * differs when the message was written in a place inside that chat, such as a Discord thread. {@code context}
 * is a line the channel adds in front of the owner's text for the model only (say, which crew the thread is
 * about); commands are read from the owner's text alone. {@code crewId} is set when that place is a crew's own, such
 * as its thread, where a plain message can answer the crew.
 */
public record MessagingMessage(
        String providerId,
        String chatId,
        String userId,
        String text,
        Optional<byte[]> audio,
        List<ChatAttachment> attachments,
        String replyChatId,
        String context,
        String replyToMessageId,
        String crewId,
        String boundThreadId
) {
    public MessagingMessage {
        attachments = List.copyOf(attachments);
        replyChatId = replyChatId == null ? chatId : replyChatId;
        context = context == null ? "" : context;
        crewId = crewId == null ? "" : crewId;
        boundThreadId = boundThreadId == null ? "" : boundThreadId;
    }

    public MessagingMessage(String providerId, String chatId, String userId, String text, Optional<byte[]> audio,
            List<ChatAttachment> attachments, String replyChatId, String context) {
        this(providerId, chatId, userId, text, audio, attachments, replyChatId, context, null, null, null);
    }

    public MessagingMessage(String providerId, String chatId, String userId, String text, Optional<byte[]> audio,
            List<ChatAttachment> attachments) {
        this(providerId, chatId, userId, text, audio, attachments, null, null, null, null, null);
    }

    public MessagingMessage(String providerId, String chatId, String userId, String text, Optional<byte[]> audio) {
        this(providerId, chatId, userId, text, audio, List.of(), null, null, null, null, null);
    }

    public static MessagingMessage text(String providerId, String chatId, String userId, String text) {
        return new MessagingMessage(providerId, chatId, userId, text, Optional.empty());
    }

    public static MessagingMessage audio(String providerId, String chatId, String userId, byte[] audioBytes) {
        return new MessagingMessage(providerId, chatId, userId, "", Optional.of(audioBytes));
    }

    /**
     * The thread this message was written in, or {@code null} when it was written in the chat itself. A reply
     * goes to {@link #replyChatId()}, which on Discord is the thread channel and on Slack stays the parent
     * channel with {@link #boundThreadId} carrying {@code thread_ts}.
     */
    public String threadId() {
        if (!boundThreadId.isEmpty()) {
            return boundThreadId;
        }
        return replyChatId.equals(chatId) ? null : replyChatId;
    }

    /** This message as written in {@code threadId}, a place inside its chat, with {@code context} for the model. */
    public MessagingMessage inThread(String threadId, String context) {
        return new MessagingMessage(providerId, chatId, userId, text, audio, attachments, threadId, context,
                replyToMessageId, crewId, null);
    }

    /**
     * This message as written in a Slack thread: {@code threadTs} is the thread root timestamp and replies
     * still post to {@code chatId} with that {@code thread_ts}.
     */
    public MessagingMessage inSlackThread(String threadTs, String context) {
        return new MessagingMessage(providerId, chatId, userId, text, audio, attachments, chatId, context,
                replyToMessageId, crewId, threadTs);
    }

    /**
     * This message as written in a Telegram forum topic: replies stay in {@code chatId} with
     * {@code message_thread_id} set to {@code topicId}.
     */
    public MessagingMessage inTelegramTopic(String topicId, String context) {
        return new MessagingMessage(providerId, chatId, userId, text, audio, attachments, chatId, context,
                replyToMessageId, crewId, topicId);
    }

    /** This message as written in {@code threadId}, the place where crew {@code crewId} talks inside its chat. */
    public MessagingMessage inCrewThread(String threadId, String crewId, String context) {
        return new MessagingMessage(providerId, chatId, userId, text, audio, attachments, threadId, context,
                replyToMessageId, crewId, null);
    }

    /** This message as a reply to {@code messageId}. */
    public MessagingMessage withReplyTo(String messageId) {
        return new MessagingMessage(providerId, chatId, userId, text, audio, attachments, replyChatId, context,
                messageId, crewId, boundThreadId.isEmpty() ? null : boundThreadId);
    }

    /** What the model reads for {@code ownerText}: the channel's context line, then the owner's words. */
    public String forModel(String ownerText) {
        return context.isEmpty() ? ownerText : context + "\n\n" + ownerText;
    }
}
