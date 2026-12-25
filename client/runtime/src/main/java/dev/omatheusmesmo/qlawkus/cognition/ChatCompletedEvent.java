package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;

import dev.langchain4j.data.message.ChatMessage;

public record ChatCompletedEvent(List<ChatMessage> messages) {
}
