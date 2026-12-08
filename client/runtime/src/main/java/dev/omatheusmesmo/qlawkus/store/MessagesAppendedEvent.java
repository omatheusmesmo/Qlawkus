package dev.omatheusmesmo.qlawkus.store;

import java.util.List;

import dev.langchain4j.data.message.ChatMessage;

/**
 * Fired (async) when new messages are appended to working memory, on any channel. Lets observers
 * archive transcripts without coupling to the chat entry points.
 */
public record MessagesAppendedEvent(String memoryId, List<ChatMessage> messages, boolean completesTurn) {

    public MessagesAppendedEvent(String memoryId, List<ChatMessage> messages) {
        this(memoryId, messages, true);
    }
}
