package dev.omatheusmesmo.qlawkus.redaction;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;

/**
 * One tier of the chat model that gets placeholders instead of sensitive values, and whose answers carry the real values
 * again. The listeners of the tier, which feed the telemetry, see the placeholders too.
 */
record RedactingChatModel(ChatModel tier, Redaction redaction) implements ChatModel {

    @Override
    public ChatResponse chat(ChatRequest request) {
        HiddenRequest hidden = redaction.hide(request);
        return hidden.originals().restore(tier.chat(hidden.request()));
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        HiddenRequest hidden = redaction.hide(request);
        return hidden.originals().restore(tier.doChat(hidden.request()));
    }

    @Override
    public CompletableFuture<ChatResponse> doChatAsync(ChatRequest request) {
        HiddenRequest hidden = redaction.hide(request);
        return tier.doChatAsync(hidden.request()).thenApply(hidden.originals()::restore);
    }

    @Override
    public ChatRequestParameters defaultRequestParameters() {
        return tier.defaultRequestParameters();
    }

    @Override
    public List<ChatModelListener> listeners() {
        return tier.listeners();
    }

    @Override
    public ModelProvider provider() {
        return tier.provider();
    }

    @Override
    public Set<Capability> supportedCapabilities() {
        return tier.supportedCapabilities();
    }
}
