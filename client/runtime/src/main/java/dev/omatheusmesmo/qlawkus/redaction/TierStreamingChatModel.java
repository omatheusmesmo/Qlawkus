package dev.omatheusmesmo.qlawkus.redaction;

import java.util.List;
import java.util.Set;

import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.omatheusmesmo.qlawkus.usage.UsageListener;
import dev.omatheusmesmo.qlawkus.usage.UsageRecorder;

/** The streaming counterpart of {@link TierChatModel}. */
public record TierStreamingChatModel(StreamingChatModel tier, Redaction redaction, List<ChatModelListener> listeners)
        implements
            StreamingChatModel {

    public TierStreamingChatModel(String name, StreamingChatModel tier, Redaction redaction, UsageRecorder usage) {
        this(tier, redaction, List.of(new UsageListener(name, usage)));
    }

    @Override
    public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
        if (!redaction.enabled()) {
            tier.chat(request, handler);
            return;
        }
        HiddenRequest hidden;
        try {
            hidden = redaction.hide(request);
        } catch (RedactionFailedException failure) {
            handler.onError(failure);
            return;
        }
        tier.chat(hidden.request(), new RestoringHandler(hidden.originals(), handler));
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
