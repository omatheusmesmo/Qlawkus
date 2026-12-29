package dev.omatheusmesmo.qlawkus.redaction;

import java.util.List;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.AudioContent;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.PdfFileContent;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.message.VideoContent;
import dev.langchain4j.model.chat.request.ChatRequest;

/**
 * A request as the provider gets it, and the way back for its answer. The messages are rewritten before any client sees
 * them, because the clients of one provider do not share a transport that could be watched instead.
 *
 * @param request the same instance when there was nothing to hide
 */
record HiddenRequest(ChatRequest request, Originals originals) {

    static HiddenRequest of(ChatRequest request, RedactionSession session, boolean restoreInReplies) {
        List<ChatMessage> messages = request.messages().stream().map(message -> hide(message, session)).toList();
        ChatRequest hidden = session.replaced().isEmpty() ? request : request.toBuilder().messages(messages).build();
        return new HiddenRequest(hidden, new Originals(session.originals(), restoreInReplies));
    }

    /** Refuses a type it does not know, so a kind of message added later is noticed and not sent as it is. */
    private static ChatMessage hide(ChatMessage message, RedactionSession session) {
        return switch (message) {
            case SystemMessage system -> system.toBuilder().text(session.redact(system.text())).build();
            case UserMessage user ->
                user.toBuilder().name(session.redact(user.name())).contents(hide(user.contents(), session)).build();
            case AiMessage ai -> ai.toBuilder().text(session.redact(ai.text())).thinking(session.redact(ai.thinking()))
                    .toolExecutionRequests(ai.toolExecutionRequests().stream().map(call -> hide(call, session)).toList())
                    .build();
            case ToolExecutionResultMessage result ->
                result.toBuilder().contents(hide(result.contents(), session)).build();
            default -> throw unknown(message);
        };
    }

    private static List<Content> hide(List<Content> contents, RedactionSession session) {
        return contents.stream().map(content -> hide(content, session)).toList();
    }

    private static Content hide(Content content, RedactionSession session) {
        return switch (content) {
            case TextContent text -> TextContent.from(session.redact(text.text()));
            case ImageContent image -> image;
            case PdfFileContent pdf -> pdf;
            case AudioContent audio -> audio;
            case VideoContent video -> video;
            default -> throw unknown(content);
        };
    }

    private static ToolExecutionRequest hide(ToolExecutionRequest call, RedactionSession session) {
        return call.toBuilder().arguments(ToolArguments.hide(call.arguments(), session)).build();
    }

    private static RedactionFailedException unknown(Object part) {
        return new RedactionFailedException("a " + part.getClass().getSimpleName() + " cannot be searched", null);
    }
}
