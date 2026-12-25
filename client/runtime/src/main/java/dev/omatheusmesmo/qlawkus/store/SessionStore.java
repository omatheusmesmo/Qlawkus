package dev.omatheusmesmo.qlawkus.store;

import java.util.List;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.session.LegacySessions;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;

/**
 * Where the facts about each conversation are kept: its kind, status, lifetime, summary and bindings. The
 * transcript is not here, it stays in {@link WorkingMemoryStore}. A read never records a new session: a conversation
 * that predates this store is answered by {@link LegacySessions} and nothing is saved until a session feature
 * saves it. The pg and hybrid backends may still copy a session that is already recorded to the side that lacks it
 * or holds an older copy.
 */
public interface SessionStore {

    /** The session recorded under {@code id}, or empty when none is. An id the backend cannot store finds nothing. */
    Optional<Session> findRecorded(String id);

    /** The recorded session, or the one {@link LegacySessions} builds for a conversation that has none yet. */
    default Optional<Session> find(String id) {
        return findRecorded(id).or(() -> LegacySessions.synthesize(id));
    }

    /**
     * The open session attached to exactly this chat and thread. A {@code null} {@code threadId} matches only a
     * binding with no thread, never a thread of that chat. A closed session is never found, and when several open
     * sessions match the most recently active one is returned. A crew session is never matched: its binding
     * records where the crew reports, and must not route the owner's messages to another conversation.
     */
    default Optional<Session> findByBinding(String providerId, String chatId, String threadId) {
        return list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED).stream()
                .filter(session -> session.kind() != SessionKind.CREW)
                .filter(session -> session.isBoundTo(providerId, chatId, threadId))
                .findFirst();
    }

    /**
     * The recorded sessions in the given statuses, or all of them when none is given, most recently active first.
     * It lists only what was saved: the synthesized legacy sessions are not in it.
     */
    List<Session> list(SessionStatus... statuses);

    /**
     * Records the session. A copy older than the one already recorded (by {@link Session#updatedAt()}) is ignored.
     *
     * @throws IllegalArgumentException when the id cannot be stored by the backend
     */
    void save(Session session);

    /**
     * Drops the recorded session. Used only after a closed session outlived
     * {@link dev.omatheusmesmo.qlawkus.config.AgentConfig.SessionSettings#closedRetentionDays()}.
     */
    void forgetRecorded(String id);

    /** Checks whether the backend can save sessions without recording one. */
    void verifyWritable();
}
