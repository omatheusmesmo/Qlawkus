package dev.omatheusmesmo.qlawkus.redaction;

import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;

/** The streaming counterpart of {@link RedactingChatModel}. */
record RedactingStreamingChatModel(StreamingChatModel tier, Redaction redaction) implements StreamingChatModel {

    @Override
    public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
        send(request, handler, tier::chat);
    }

    @Override
    public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
        send(request, handler, tier::doChat);
    }

    private void send(ChatRequest request, StreamingChatResponseHandler handler,
            BiConsumer<ChatRequest, StreamingChatResponseHandler> call) {
        HiddenRequest hidden;
        try {
            hidden = redaction.hide(request);
        } catch (RedactionFailedException failure) {
            handler.onError(failure);
            return;
        }
        call.accept(hidden.request(), new RestoringHandler(hidden.originals(), handler));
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
