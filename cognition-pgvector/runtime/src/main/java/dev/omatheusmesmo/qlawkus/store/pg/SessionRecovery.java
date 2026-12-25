package dev.omatheusmesmo.qlawkus.store.pg;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;

import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSessionStore;
import io.quarkus.logging.Log;

/**
 * Reads sessions from the files and from PostgreSQL, keeps the copy with the newer {@code updatedAt} and repairs
 * the stale side. The files are always read, so a deployment that switches from markdown to PostgreSQL keeps what
 * its files hold; only the hybrid backend writes the files back.
 */
final class SessionRecovery {

    private SessionRecovery() {
    }

    static Optional<Session> loadOne(String id, MarkdownSessionStore files, SessionRepository database,
            boolean mirrorFiles) {
        var fileRead = read("files", () -> files.findRecorded(id));
        var databaseRead = read("PostgreSQL", () -> database.find(id));
        return resolve(fileRead.flatMap(found -> found), databaseRead.flatMap(found -> found), files, database,
                fileRead.isPresent(), databaseRead.isPresent(), mirrorFiles);
    }

    static List<Session> loadAll(MarkdownSessionStore files, SessionRepository database, boolean mirrorFiles,
            SessionStatus... statuses) {
        var fileRead = read("files", files::list);
        var databaseRead = read("PostgreSQL", database::listAll);
        Map<String, Session> fileSessions = byId(fileRead.orElseGet(List::of));
        Map<String, Session> databaseSessions = byId(databaseRead.orElseGet(List::of));
        var ids = new TreeSet<>(fileSessions.keySet());
        ids.addAll(databaseSessions.keySet());
        Set<SessionStatus> wanted = statuses.length == 0 ? EnumSet.allOf(SessionStatus.class)
                : EnumSet.copyOf(List.of(statuses));
        var latest = new ArrayList<Session>();
        for (String id : ids) {
            resolve(Optional.ofNullable(fileSessions.get(id)), Optional.ofNullable(databaseSessions.get(id)), files,
                    database, fileRead.isPresent(), databaseRead.isPresent(), mirrorFiles)
                    .filter(session -> wanted.contains(session.status()))
                    .ifPresent(latest::add);
        }
        latest.sort(Session.MOST_RECENT_FIRST);
        return List.copyOf(latest);
    }

    private static Optional<Session> resolve(Optional<Session> file, Optional<Session> stored,
            MarkdownSessionStore files, SessionRepository database, boolean filesReadable, boolean databaseReadable,
            boolean mirrorFiles) {
        if (stored.isEmpty() || (file.isPresent() && file.get().updatedAt().isAfter(stored.get().updatedAt()))) {
            file.filter(session -> databaseReadable).ifPresent(
                    session -> repair("PostgreSQL", () -> database.save(session, false)));
            return file;
        }
        Session winner = stored.get();
        if (mirrorFiles && filesReadable && (file.isEmpty() || winner.updatedAt().isAfter(file.get().updatedAt()))) {
            repair("files", () -> files.save(winner));
        }
        return stored;
    }

    private static Map<String, Session> byId(List<Session> sessions) {
        Map<String, Session> byId = new TreeMap<>();
        sessions.forEach(session -> byId.put(session.id(), session));
        return byId;
    }

    private static <T> Optional<T> read(String backend, Supplier<T> source) {
        try {
            return Optional.of(source.get());
        } catch (RuntimeException failure) {
            Log.warnf("Could not read sessions from %s: error=%s", backend, failure.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static void repair(String backend, Runnable persist) {
        try {
            persist.run();
        } catch (RuntimeException failure) {
            Log.warnf("Could not recover sessions in %s: error=%s", backend, failure.getClass().getSimpleName());
        }
    }
}
