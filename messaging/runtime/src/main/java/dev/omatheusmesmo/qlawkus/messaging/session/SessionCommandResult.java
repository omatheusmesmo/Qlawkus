package dev.omatheusmesmo.qlawkus.messaging.session;

import java.util.Optional;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;

/** Where a session command reply goes, which can differ after opening a native thread. */
public record SessionCommandResult(String text, String replyChatId, Optional<String> replyThreadId) {

    public SessionCommandResult(String text, String replyChatId) {
        this(text, replyChatId, Optional.empty());
    }

    public static SessionCommandResult forMessage(String text, MessagingMessage message) {
        return new SessionCommandResult(text, message.replyChatId(),
                Optional.ofNullable(message.threadId()).filter(tid -> message.chatId().equals(message.replyChatId())));
    }
}
