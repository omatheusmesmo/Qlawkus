package dev.omatheusmesmo.qlawkus.session;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.tool.BoundaryNotes;
import io.quarkus.logging.Log;

/**
 * What the owner's sessions wrote to each other and has not been read yet, in memory. It also knows how far the messages a
 * session read since the owner last wrote there have come, so {@link SessionMessages} can stop a chain of them.
 */
@ApplicationScoped
public class SessionMailbox implements BoundaryNotes {

    static final int MAX_WAITING = 20;

    private record Letter(String text, int hops) {
    }

    private final SessionStore sessions;
    private final Map<String, Deque<Letter>> waiting = new HashMap<>();
    private final Map<String, Integer> hops = new HashMap<>();
    private volatile boolean several;

    @Inject
    public SessionMailbox(SessionStore sessions) {
        this.sessions = sessions;
    }

    /** The owner wrote in a session, so what other sessions wrote there before no longer counts. */
    public void ownerTurnStarts(String conversation) {
        forgetHops(conversation);
        try {
            several = open().size() > 1;
        } catch (RuntimeException e) {
            Log.warnf("Could not count the open sessions (%s)", e.getClass().getSimpleName());
        }
    }

    /** Whether there was more than one open session when the owner last wrote. */
    boolean hasSeveral() {
        return several;
    }

    /** The sessions the owner has open. */
    List<Session> open() {
        return sessions.list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED).stream()
                .filter(session -> session.kind() == SessionKind.MAIN || session.kind() == SessionKind.TASK)
                .toList();
    }

    Optional<Session> open(String id) {
        return open().stream().filter(session -> session.id().equals(id)).findFirst();
    }

    /** How many sessions the messages read here came through, or zero when none was read since the owner last wrote. */
    synchronized int hopsOf(String conversation) {
        return hops.getOrDefault(conversation, 0);
    }

    /** Leaves a message for a session, unless too many wait there already. */
    synchronized boolean leave(String session, String text, int hops) {
        Deque<Letter> letters = waiting.computeIfAbsent(session, id -> new ArrayDeque<>());
        return letters.size() < MAX_WAITING && letters.add(new Letter(text, hops));
    }

    /** The messages a turn of its own starts with. */
    synchronized List<Note> openTurn(String session) {
        forgetHops(session);
        return drain(session);
    }

    @Override
    public synchronized List<Note> drain(String conversation) {
        Deque<Letter> letters = waiting.remove(conversation);
        if (letters == null) {
            return List.of();
        }
        letters.forEach(letter -> hops.merge(conversation, letter.hops(), Math::max));
        return letters.stream().map(letter -> new Note(Author.SESSION, letter.text())).toList();
    }

    private synchronized void forgetHops(String conversation) {
        hops.remove(conversation);
    }
}
