package dev.omatheusmesmo.qlawkus.messaging.slack;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;

class InMemorySessionStore implements SessionStore {

    final Map<String, Session> recorded = new LinkedHashMap<>();

    @Override
    public Optional<Session> findRecorded(String id) {
        return Optional.ofNullable(recorded.get(id));
    }

    @Override
    public List<Session> list(SessionStatus... statuses) {
        Set<SessionStatus> wanted = statuses.length == 0
                ? EnumSet.allOf(SessionStatus.class)
                : EnumSet.copyOf(List.of(statuses));
        return recorded.values().stream().filter(session -> wanted.contains(session.status()))
                .sorted(Session.MOST_RECENT_FIRST).toList();
    }

    @Override
    public void save(Session session) {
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
