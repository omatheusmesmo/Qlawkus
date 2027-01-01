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
import dev.omatheusmesmo.qlawkus.usage.SpendGate;
import dev.omatheusmesmo.qlawkus.usage.UsageListener;
import dev.omatheusmesmo.qlawkus.usage.UsageRecorder;

/**
 * One tier of the chat model with its answers counted. With redaction on it gets placeholders instead of sensitive values,
 * and its answers carry the real values again. It is called through {@code chat()}, so its own listeners, which feed the
 * telemetry, run and see the placeholders too. The only listener here is the one that counts. A call that would go over
 * the spending limit is refused here, because every caller of a model goes through a tier.
 */
public record TierChatModel(ChatModel tier, Redaction redaction, SpendGate spending,
        List<ChatModelListener> listeners) implements ChatModel {

    public TierChatModel(String name, ChatModel tier, Redaction redaction, UsageRecorder usage,
            SpendGate spending) {
        this(tier, redaction, spending, List.of(new UsageListener(name, usage, spending)));
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        spending.admit(request);
        if (!redaction.enabled()) {
            return tier.chat(request);
        }
        HiddenRequest hidden = redaction.hide(request);
        return hidden.originals().restore(tier.chat(hidden.request()));
    }

    @Override
    public CompletableFuture<ChatResponse> doChatAsync(ChatRequest request) {
        spending.admit(request);
        if (!redaction.enabled()) {
            return tier.chatAsync(request);
        }
        HiddenRequest hidden = redaction.hide(request);
        return tier.chatAsync(hidden.request()).thenApply(hidden.originals()::restore);
    }

    @Override
    public ChatRequestParameters defaultRequestParameters() {
        return tier.defaultRequestParameters();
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
