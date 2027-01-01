package dev.omatheusmesmo.qlawkus.usage;

import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;

/**
 * Counts the answers of one tier. The origin is read when the request leaves, because a streamed answer arrives on a thread
 * that knows nothing of the turn.
 */
public record UsageListener(String tier, UsageRecorder usage, SpendGate spending) implements ChatModelListener {

    @Override
    public void onRequest(ChatModelRequestContext request) {
        request.attributes().put(UsageOrigin.class, usage.origin());
    }

    @Override
    public void onResponse(ChatModelResponseContext answer) {
        usage.answered(tier, (UsageOrigin) answer.attributes().get(UsageOrigin.class), answer);
        spending.counted();
    }
}
