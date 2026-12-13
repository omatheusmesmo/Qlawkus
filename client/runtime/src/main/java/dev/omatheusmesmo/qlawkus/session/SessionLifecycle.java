package dev.omatheusmesmo.qlawkus.session;

import dev.langchain4j.data.message.ChatMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What a conversation does when it has been idle past {@code qlawkus.agent.context-ttl-minutes}, decided by
 * the session's lifetime.
 *
 * <p>A {@link Lifetime#PERSISTENT} session is suspended with a saved summary and resumed by the message that
 * ends the silence, so the conversation, its transcript and its summary survive. The transcript is never
 * archived or rewritten here, and a suspension that cannot get a summary changes nothing: the session stays
 * active and the next turn tries again. The main conversation is persistent unless
 * {@code qlawkus.agent.session.main-lifetime} says otherwise.
 *
 * <p>An {@link Lifetime#EPHEMERAL} conversation, and one whose id cannot be a session id
 * ({@link SessionIds#isStorable}), is archived and starts blank, exactly as before sessions existed. Unattended
 * conversations are never touched.
 *
 * <p>Only an owner-initiated turn ({@link #beginTurn}) suspends, resumes and counts as activity. A routine or a
 * scheduled task ({@link #beginBackgroundTurn}) must not keep a session from going idle, nor wake it.
 *
 * <p>A session nobody has recorded yet (the main conversation after an upgrade) is judged by the stamps of its
 * messages, because its synthesized record carries the epoch; the first owner turn records it. A transition
 * runs under a lock per conversation so two messages arriving together summarize once. The summary is a model
 * call, so no store transaction is held across it.
 */
@ApplicationScoped
public class SessionLifecycle {

    /** What a turn that starts a conversation changed in it. */
    public enum Change {
        NONE,
        RESUMED,
        EXPIRED
    }

    /**
     * What {@link #beginTurn} did.
     *
     * @param change what happened
     * @param idle how long the conversation had been idle
     * @param title the session title, or {@code null}
     * @param messages how many messages the conversation holds
     */
    public record TurnStart(Change change, Duration idle, String title, int messages) {

        static final TurnStart NONE = new TurnStart(Change.NONE, Duration.ZERO, null, 0);

        /** The one fixed line the owner is shown for this change, or {@code null} when nothing changed. Never carries message text. */
        public String announcement() {
            return switch (change) {
                case RESUMED -> "Resumed " + (title == null ? "the conversation" : "\"" + title + "\"") + " after "
                        + idleText(idle) + ". Summary kept, " + messages + " messages in the conversation.";
                case EXPIRED -> "Context reset after " + idleText(idle) + " idle (ephemeral session).";
                case NONE -> null;
            };
        }
    }

    private final AgentConfig config;
    private final WorkingMemoryStore store;
    private final SessionStore sessions;
    private final SessionSummarizer summarizer;
    private final TaskLedgers ledgers;
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    @Inject
    public SessionLifecycle(AgentConfig config, WorkingMemoryStore store, SessionStore sessions,
            SessionSummarizer summarizer, TaskLedgers ledgers) {
        this.config = config;
        this.store = store;
        this.sessions = sessions;
        this.summarizer = summarizer;
        this.ledgers = ledgers;
    }

    /** Starts an owner-initiated turn in {@code memoryId}: suspends and resumes or resets it when it was idle. */
    public TurnStart beginTurn(String memoryId) {
        if (!applies(memoryId)) {
            return TurnStart.NONE;
        }
        if (lifetimeOf(memoryId) == Lifetime.EPHEMERAL) {
            return expire(memoryId);
        }
        synchronized (locks.computeIfAbsent(memoryId, id -> new Object())) {
            return persistentTurn(memoryId);
        }
    }

    /** Starts a routine or scheduled task in {@code memoryId}: resets an idle ephemeral conversation, nothing else. */
    public void beginBackgroundTurn(String memoryId) {
        if (applies(memoryId) && lifetimeOf(memoryId) == Lifetime.EPHEMERAL) {
            expire(memoryId);
        }
    }

    /** Drops the saved summary of {@code memoryId}, after a reset, and leaves the session active. */
    public void forgetSummary(String memoryId) {
        if (!SessionIds.isStorable(memoryId)) {
            return;
        }
        synchronized (locks.computeIfAbsent(memoryId, id -> new Object())) {
            sessions.findRecorded(memoryId)
                    .filter(session -> session.summary() != null)
                    .ifPresent(session -> sessions.save(session.withoutSummary(Instant.now())));
        }
    }

    private boolean applies(String memoryId) {
        return config.contextTtlMinutes() > 0 && !ConversationId.isUnattended(memoryId);
    }

    private Lifetime lifetimeOf(String memoryId) {
        if (!SessionIds.isStorable(memoryId)) {
            return Lifetime.EPHEMERAL;
        }
        if (ConversationId.SHARED.equals(memoryId) || ConversationId.REST.equals(memoryId)) {
            return config.session().mainLifetime();
        }
        return sessions.findRecorded(memoryId).map(Session::lifetime).orElse(Lifetime.EPHEMERAL);
    }

    private TurnStart expire(String memoryId) {
        Instant last = store.lastActivity(memoryId);
        if (last == null) {
            return TurnStart.NONE;
        }
        Duration idle = Duration.between(last, Instant.now());
        if (idle.toMinutes() < config.contextTtlMinutes()) {
            return TurnStart.NONE;
        }
        store.archiveMessages(memoryId);
        ledgers.clear(memoryId);
        Log.infof("SessionLifecycle: conversation id=%s idle >= %d min, context reset", memoryId,
                config.contextTtlMinutes());
        return new TurnStart(Change.EXPIRED, idle, null, 0);
    }

    private TurnStart persistentTurn(String memoryId) {
        Instant now = Instant.now();
        Optional<Session> recorded = sessions.findRecorded(memoryId);
        Instant last = recorded.map(Session::lastActivityAt).orElseGet(() -> store.lastActivity(memoryId));
        Session session = recorded.orElseGet(() -> opened(memoryId, last == null ? now : last, now));
        Duration idle = last == null ? Duration.ZERO : Duration.between(last, now);

        if (session.status() == SessionStatus.SUSPENDED) {
            return resume(session, idle, now);
        }
        if (idle.toMinutes() >= config.contextTtlMinutes()) {
            List<ChatMessage> transcript = store.getMessages(memoryId);
            if (!transcript.isEmpty()) {
                return suspendAndResume(session, transcript, idle, now);
            }
        }
        sessions.save(session.touched(now));
        return TurnStart.NONE;
    }

    private TurnStart suspendAndResume(Session session, List<ChatMessage> transcript, Duration idle, Instant now) {
        String summary;
        try {
            summary = summarizer.summarize(session.summary(), transcript);
        } catch (RuntimeException e) {
            Log.warnf("SessionLifecycle: conversation id=%s kept active, summary failed: %s", session.id(),
                    e.getClass().getName());
            return TurnStart.NONE;
        }
        if (summary == null || summary.isBlank()) {
            Log.warnf("SessionLifecycle: conversation id=%s kept active, the summary was empty", session.id());
            return TurnStart.NONE;
        }
        Session suspended = session.suspended(summary.strip(), now);
        sessions.save(suspended);
        Log.infof("SessionLifecycle: conversation id=%s idle >= %d min, suspended with a summary", session.id(),
                config.contextTtlMinutes());
        sessions.save(suspended.resumed(Instant.now()));
        return new TurnStart(Change.RESUMED, idle, session.title(), transcript.size());
    }

    private TurnStart resume(Session session, Duration idle, Instant now) {
        sessions.save(session.resumed(now));
        return new TurnStart(Change.RESUMED, idle, session.title(), store.getMessages(session.id()).size());
    }

    private static Session opened(String memoryId, Instant lastActivity, Instant now) {
        Session synthesized = LegacySessions.synthesize(memoryId).orElseThrow();
        return new Session(memoryId, synthesized.kind(), SessionStatus.ACTIVE, Lifetime.PERSISTENT, null, null, null,
                null, now, lastActivity, now, null, null, List.of());
    }

    public static String idleText(Duration idle) {
        long minutes = idle.toMinutes();
        if (minutes < 60) {
            return minutes + " min";
        }
        long hours = minutes / 60;
        if (hours < 24) {
            return hours + " h" + (minutes % 60 == 0 ? "" : " " + (minutes % 60) + " min");
        }
        long days = hours / 24;
        return days + " d" + (hours % 24 == 0 ? "" : " " + (hours % 24) + " h");
    }
}
