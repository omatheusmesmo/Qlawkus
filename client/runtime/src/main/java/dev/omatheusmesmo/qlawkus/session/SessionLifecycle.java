package dev.omatheusmesmo.qlawkus.session;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.model.SummaryUnavailableException;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.infrastructure.Infrastructure;

/**
 * What a conversation does when it has been idle past {@code qlawkus.agent.context-ttl-minutes}, decided by
 * the session's lifetime.
 *
 * <p>
 * A {@link Lifetime#PERSISTENT} session is resumed by the message that ends the silence, which is answered at
 * once: the summary of what came before is written in the background and reaches the turns that start after it is
 * done. The transcript is never archived or rewritten here, so a summary that fails costs nothing but the notes: the
 * session keeps the summary it had, and the next pause asks for a new one. The main conversation is persistent
 * unless {@code qlawkus.agent.session.main-lifetime} says otherwise.
 *
 * <p>
 * An {@link Lifetime#EPHEMERAL} conversation, and one whose id cannot be a session id
 * ({@link SessionIds#isStorable}), is archived and starts blank, exactly as before sessions existed. Unattended
 * conversations are never touched.
 *
 * <p>
 * Only an owner-initiated turn ({@link #beginTurn}) suspends, resumes and counts as activity. A routine or a
 * scheduled task ({@link #beginBackgroundTurn}) must not keep a session from going idle, nor wake it.
 *
 * <p>
 * A session nobody has recorded yet (the main conversation after an upgrade) is judged by the stamps of its
 * messages, because its synthesized record carries the epoch; the first owner turn records it. A transition
 * runs under a lock per conversation so two messages arriving together summarize once. The summary is a model
 * call, so neither the lock nor a store transaction is held across it: a reset that happens meanwhile withdraws the
 * request, and the late summary is dropped.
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

        /**
         * The one fixed line the owner is shown for this change, or {@code null} when nothing changed. Never carries message
         * text.
         */
        public String announcement() {
            return switch (change) {
                case RESUMED -> "Resumed " + (title == null ? "the conversation" : "\"" + title + "\"") + " after "
                        + idleText(idle) + ". " + messages + " messages in the conversation.";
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
    private final PermissionService permissions;
    private final SessionMailbox mailbox;
    private final Executor background;
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> summaries = new ConcurrentHashMap<>();

    @Inject
    public SessionLifecycle(AgentConfig config, WorkingMemoryStore store, SessionStore sessions,
            SessionSummarizer summarizer, TaskLedgers ledgers, PermissionService permissions, SessionMailbox mailbox) {
        this(config, store, sessions, summarizer, ledgers, permissions, mailbox,
                task -> Infrastructure.getDefaultWorkerPool().execute(task));
    }

    SessionLifecycle(AgentConfig config, WorkingMemoryStore store, SessionStore sessions,
            SessionSummarizer summarizer, TaskLedgers ledgers, PermissionService permissions, SessionMailbox mailbox,
            Executor background) {
        this.config = config;
        this.store = store;
        this.sessions = sessions;
        this.summarizer = summarizer;
        this.ledgers = ledgers;
        this.permissions = permissions;
        this.mailbox = mailbox;
        this.background = background;
    }

    /** Starts an owner-initiated turn in {@code memoryId}: resumes or resets it when it was idle. */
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
            summaries.remove(memoryId);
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
        permissions.endConversation(memoryId);
        permissions.closeSession(memoryId);
        mailbox.closeSession(memoryId);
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
                sessions.save(session.resumed(now));
                summarizeInBackground(memoryId, session.summary(), transcript);
                return new TurnStart(Change.RESUMED, idle, session.title(), transcript.size());
            }
        }
        sessions.save(session.touched(now));
        return TurnStart.NONE;
    }

    private void summarizeInBackground(String memoryId, String previous, List<ChatMessage> transcript) {
        Object request = new Object();
        if (summaries.putIfAbsent(memoryId, request) != null) {
            return;
        }
        try {
            background.execute(() -> summarize(memoryId, previous, transcript, request));
        } catch (RejectedExecutionException e) {
            summaries.remove(memoryId, request);
            Log.warnf("SessionLifecycle: conversation id=%s resumed without a new summary, no worker took it",
                    memoryId);
        }
    }

    private void summarize(String memoryId, String previous, List<ChatMessage> transcript, Object request) {
        try {
            String summary = summarizer.summarize(previous, transcript);
            if (summary == null || summary.isBlank()) {
                throw new SummaryUnavailableException("the summary was empty");
            }
            saveSummary(memoryId, summary.strip(), request);
        } catch (RuntimeException e) {
            Log.warnf("SessionLifecycle: conversation id=%s resumed without a new summary: %s", memoryId,
                    e instanceof SummaryUnavailableException ? e.getMessage() : e.getClass().getName());
        } finally {
            summaries.remove(memoryId, request);
        }
    }

    private void saveSummary(String memoryId, String summary, Object request) {
        synchronized (locks.computeIfAbsent(memoryId, id -> new Object())) {
            if (summaries.get(memoryId) != request) {
                return;
            }
            sessions.findRecorded(memoryId)
                    .filter(session -> session.status() == SessionStatus.ACTIVE)
                    .ifPresent(session -> {
                        sessions.save(session.summarized(summary, Instant.now()));
                        Log.infof("SessionLifecycle: conversation id=%s has a new summary of the turns before its pause",
                                memoryId);
                    });
        }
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
