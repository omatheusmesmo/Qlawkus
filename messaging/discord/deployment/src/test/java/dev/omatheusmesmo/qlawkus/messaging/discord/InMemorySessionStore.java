package dev.omatheusmesmo.qlawkus.messaging.discord;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;

/** A session store that keeps its records in a map and counts how often it is listed or saved. */
class InMemorySessionStore implements SessionStore {

    final Map<String, Session> recorded = new LinkedHashMap<>();
    int listCalls;
    int saveCalls;
    RuntimeException failOnSave;

    @Override
    public Optional<Session> findRecorded(String id) {
        return Optional.ofNullable(recorded.get(id));
    }

    @Override
    public List<Session> list(SessionStatus... statuses) {
        listCalls++;
        Set<SessionStatus> wanted = statuses.length == 0
                ? EnumSet.allOf(SessionStatus.class)
                : EnumSet.copyOf(List.of(statuses));
        return recorded.values().stream().filter(session -> wanted.contains(session.status()))
                .sorted(Session.MOST_RECENT_FIRST).toList();
    }

    @Override
    public void save(Session session) {
        saveCalls++;
        if (failOnSave != null) {
            throw failOnSave;
        }
        recorded.put(session.id(), session);
    }

    @Override
    public void forgetRecorded(String id) {
        recorded.remove(id);
    }

    @Override
    public void verifyWritable() {
    }
}
