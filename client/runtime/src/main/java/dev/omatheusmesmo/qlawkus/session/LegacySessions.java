package dev.omatheusmesmo.qlawkus.session;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;

/**
 * The one place that decides a session's kind and lifetime from a conversation id. A conversation that
 * predates the session record has none, so a store answers with what this builds; the result is never
 * saved, so reading changes nothing. The timestamps are the epoch: any recorded copy is newer.
 *
 * <p>
 * The shared and REST conversations are persistent main sessions. A crew worker, the system reflection, the
 * heartbeat and a webhook trigger are ephemeral, with no ttl: they are emptied around each run by their own
 * code. An archived transcript and any id this does not know have no session.
 */
public final class LegacySessions {

    private LegacySessions() {
    }

    public static Optional<Session> synthesize(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        if (ConversationId.SHARED.equals(id) || ConversationId.REST.equals(id)) {
            return Optional.of(of(id, SessionKind.MAIN, Lifetime.PERSISTENT));
        }
        if (ConversationId.isCrew(id)) {
            return Optional.of(of(id, SessionKind.CREW, Lifetime.EPHEMERAL));
        }
        if (ConversationId.SYSTEM.equals(id) || ConversationId.HEARTBEAT.equals(id) || ConversationId.isTrigger(id)) {
            return Optional.of(of(id, SessionKind.SYSTEM, Lifetime.EPHEMERAL));
        }
        return Optional.empty();
    }

    /** The conversation a chat keeps for itself when the context is not shared; its id is not a storable one. */
    public static Session perChat(String providerId, String chatId) {
        return of(providerId + ":" + chatId, SessionKind.MAIN, Lifetime.PERSISTENT);
    }

    private static Session of(String id, SessionKind kind, Lifetime lifetime) {
        return new Session(id, kind, SessionStatus.ACTIVE, lifetime, null, null, null, null, Instant.EPOCH,
                Instant.EPOCH, Instant.EPOCH, null, null, List.of());
    }
}
