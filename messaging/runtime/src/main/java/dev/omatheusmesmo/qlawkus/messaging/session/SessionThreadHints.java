package dev.omatheusmesmo.qlawkus.messaging.session;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.ProviderRegistry;

/** Suggests starting a task when the owner writes in an unbound native thread. */
public final class SessionThreadHints {

    private static final String HINT = "\n\nSend `/new` to start a task in this thread.";

    private SessionThreadHints() {
    }

    public static String appendIfNeeded(MessagingMessage message, String memoryId, String response,
            ProviderRegistry providers) {
        if (message.threadId() == null || !message.crewId().isEmpty()) {
            return response;
        }
        if (!ConversationId.SHARED.equals(memoryId) && !ConversationId.REST.equals(memoryId)) {
            return response;
        }
        ChannelCapabilities capabilities = providers.capabilitiesOf(message.providerId());
        if (!capabilities.supports(ChannelCapabilities.Feature.NATIVE_THREADS)
                && !capabilities.supports(ChannelCapabilities.Feature.TOPICS)) {
            return response;
        }
        return response + HINT;
    }
}
