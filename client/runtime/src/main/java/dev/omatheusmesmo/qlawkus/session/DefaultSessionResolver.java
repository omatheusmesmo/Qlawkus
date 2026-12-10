package dev.omatheusmesmo.qlawkus.session;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Optional;

/**
 * Resolves a request in this order, and the first match wins:
 *
 * <ol>
 * <li>the session the request names, which must exist and not be closed;
 * <li>the open session bound to exactly this provider, chat and thread, a {@code null} thread matching only a
 * binding with no thread, so a thread nobody bound never borrows the session of its chat. A crew session is
 * not one of them: its binding records the thread where the crew reports, and the owner's question there is
 * still answered in the owner's conversation;
 * <li>the conversation of the origin: the heartbeat and the startup thought keep their own system
 * conversations;
 * <li>the main session, {@link ConversationId#SHARED}. With {@code qlawkus.agent.shared-context.enabled} off,
 * each chat keeps {@code provider:chat} and the REST, console, voice and scheduled-task origins keep
 * {@link ConversationId#REST}, as before sessions existed.
 * </ol>
 *
 * <p>A routine and a scheduled task resolve to the main session. They could get a session of their own, but
 * nothing drops an ephemeral session after its ttl yet, so that waits for the change that adds it.
 *
 * <p>A message in a thread nobody bound resolves to the main session and never creates one: the owner creates
 * sessions.
 */
@ApplicationScoped
@DefaultBean
public class DefaultSessionResolver implements SessionResolver {

    private final SessionStore store;
    private final AgentConfig config;

    @Inject
    public DefaultSessionResolver(SessionStore store, AgentConfig config) {
        this.store = store;
        this.config = config;
    }

    @Override
    public Session resolve(SessionRequest request) {
        if (request.explicitSessionId() != null) {
            return open(request.explicitSessionId());
        }
        Optional<Session> bound = bound(request);
        if (bound.isPresent()) {
            return bound.get();
        }
        return switch (request.origin()) {
            case HEARTBEAT -> known(ConversationId.HEARTBEAT);
            case STARTUP -> known(ConversationId.SYSTEM);
            case CREW -> throw new IllegalArgumentException("a crew turn names its session");
            default -> main(request);
        };
    }

    private Session open(String sessionId) {
        return store.find(sessionId).filter(session -> session.status() != SessionStatus.CLOSED)
                .orElseThrow(() -> new UnknownSessionException(sessionId));
    }

    private Optional<Session> bound(SessionRequest request) {
        if (request.providerId() == null || request.chatId() == null) {
            return Optional.empty();
        }
        return store.findByBinding(request.providerId(), request.chatId(), request.threadId());
    }

    private Session main(SessionRequest request) {
        if (config.sharedContext().enabled()) {
            return known(ConversationId.SHARED);
        }
        boolean answersInAChat = request.providerId() != null && request.chatId() != null
                && (request.origin() == SessionOrigin.CHAT || request.origin() == SessionOrigin.ROUTINE);
        return answersInAChat ? LegacySessions.perChat(request.providerId(), request.chatId())
                : known(ConversationId.REST);
    }

    private Session known(String id) {
        return store.find(id).orElseGet(() -> LegacySessions.synthesize(id).orElseThrow());
    }
}
