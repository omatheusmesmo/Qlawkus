package dev.omatheusmesmo.qlawkus.redaction;

import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.CompleteToolCall;
import dev.langchain4j.model.chat.response.PartialResponse;
import dev.langchain4j.model.chat.response.PartialResponseContext;
import dev.langchain4j.model.chat.response.PartialThinking;
import dev.langchain4j.model.chat.response.PartialThinkingContext;
import dev.langchain4j.model.chat.response.PartialToolCall;
import dev.langchain4j.model.chat.response.PartialToolCallContext;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;

/**
 * Restores a reply while it streams. A placeholder usually arrives in several pieces, so the end of the text is held back
 * while it may still become one, and passed on with the piece that settles it.
 */
final class RestoringHandler implements StreamingChatResponseHandler {

    private static final Pattern MAY_BECOME_ONE = Pattern.compile("\\[(?:[A-Za-z]\\w{0,80})?$");

    private final Originals originals;
    private final StreamingChatResponseHandler downstream;
    private final StringBuilder held = new StringBuilder();
    private Consumer<String> out;

    RestoringHandler(Originals originals, StreamingChatResponseHandler downstream) {
        this.originals = originals;
        this.downstream = downstream;
        this.out = downstream::onPartialResponse;
    }

    @Override
    public void onPartialResponse(String partial) {
        out = downstream::onPartialResponse;
        accept(partial);
    }

    @Override
    public void onPartialResponse(PartialResponse partial, PartialResponseContext context) {
        out = text -> downstream.onPartialResponse(new PartialResponse(text), context);
        accept(partial.text());
    }

    private void accept(String partial) {
        held.append(partial);
        Matcher unfinished = MAY_BECOME_ONE.matcher(held);
        release(unfinished.find() ? unfinished.start() : held.length());
    }

    private void release(int length) {
        if (length > 0) {
            String ready = originals.inText(held.substring(0, length));
            held.delete(0, length);
            out.accept(ready);
        }
    }

    @Override
    public void onPartialThinking(PartialThinking thinking) {
        downstream.onPartialThinking(thinking);
    }

    @Override
    public void onPartialThinking(PartialThinking thinking, PartialThinkingContext context) {
        downstream.onPartialThinking(thinking, context);
    }

    @Override
    public void onPartialToolCall(PartialToolCall call) {
        release(held.length());
        downstream.onPartialToolCall(call);
    }

    @Override
    public void onPartialToolCall(PartialToolCall call, PartialToolCallContext context) {
        release(held.length());
        downstream.onPartialToolCall(call, context);
    }

    @Override
    public void onCompleteToolCall(CompleteToolCall call) {
        release(held.length());
        downstream.onCompleteToolCall(new CompleteToolCall(call.index(), originals.restore(call.toolExecutionRequest())));
    }

    @Override
    public void onUnmappedRawEvent(Object event) {
        downstream.onUnmappedRawEvent(event);
    }

    @Override
    public void onCompleteResponse(ChatResponse response) {
        release(held.length());
        downstream.onCompleteResponse(originals.restore(response));
    }

    @Override
    public void onError(Throwable error) {
        release(held.length());
        downstream.onError(error);
    }
}
