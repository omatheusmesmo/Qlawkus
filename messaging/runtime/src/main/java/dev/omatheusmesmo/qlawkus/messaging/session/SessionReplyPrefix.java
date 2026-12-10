package dev.omatheusmesmo.qlawkus.messaging.session;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
import dev.omatheusmesmo.qlawkus.messaging.ProviderRegistry;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** Adds a short task prefix on channels that have no native thread or topic for the current session. */
@ApplicationScoped
public class SessionReplyPrefix {

    private final ProviderRegistry providers;
    private final SessionStore sessions;

    @Inject
    public SessionReplyPrefix(ProviderRegistry providers, SessionStore sessions) {
        this.providers = providers;
        this.sessions = sessions;
    }

    public String apply(String providerId, String conversationId, String text) {
        if (text == null || conversationId == null || ConversationId.SHARED.equals(conversationId)) {
            return text;
        }
        ChannelCapabilities capabilities = providers.capabilitiesOf(providerId);
        if (capabilities.supports(ChannelCapabilities.Feature.NATIVE_THREADS)
                || capabilities.supports(ChannelCapabilities.Feature.TOPICS)) {
            return text;
        }
        return sessions.find(conversationId)
                .filter(session -> session.kind() != SessionKind.MAIN)
                .filter(session -> session.status() == SessionStatus.ACTIVE)
                .map(session -> {
                    String title = session.title() == null ? session.id() : session.title();
                    return "[task: " + title + "] " + text;
                })
                .orElse(text);
    }
}
