package dev.omatheusmesmo.qlawkus.session;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.dto.SessionContextItem;
import dev.omatheusmesmo.qlawkus.dto.SessionListItem;
import dev.omatheusmesmo.qlawkus.dto.SessionMessagesPage;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;

/**
 * Owner-facing session listing, creation, close and context for REST and the console. The messaging
 * {@code SessionCommands} stay on the chat path; this service mirrors their rules without bindings.
 */
@ApplicationScoped
public class OwnerSessions {

    public static final String MAIN_CANNOT_CLOSE = "The main session cannot be closed.";

    private final SessionStore store;
    private final AgentConfig config;
    private final WorkingMemoryStore transcripts;
    private final SessionCompactionTracker compaction;
    private final TaskLedgers ledgers;
    private final PermissionService permissions;
    private final SessionTranscript transcript;
    private final SessionMailbox mailbox;
    private final int ownerContextWindow;

    @Inject
    public OwnerSessions(
            SessionStore store,
            AgentConfig config,
            WorkingMemoryStore transcripts,
            SessionCompactionTracker compaction,
            TaskLedgers ledgers,
            PermissionService permissions,
            SessionTranscript transcript,
            SessionMailbox mailbox,
            @ConfigProperty(name = "quarkus.langchain4j.compaction.profiles.\"owner\".budget.context-window", defaultValue = "32000") int ownerContextWindow) {
        this.store = store;
        this.config = config;
        this.transcripts = transcripts;
        this.compaction = compaction;
        this.ledgers = ledgers;
        this.permissions = permissions;
        this.transcript = transcript;
        this.mailbox = mailbox;
        this.ownerContextWindow = ownerContextWindow;
    }

    public List<SessionListItem> list(SessionStatus... statuses) {
        List<Session> sessions = statuses.length == 0
                ? store.list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED, SessionStatus.CLOSED)
                : store.list(statuses);
        List<Session> ownerSessions = new ArrayList<>(sessions);
        ownerSessions.removeIf(OwnerSessions::isInternal);
        ownerSessions.sort(Session.MOST_RECENT_FIRST);
        return ownerSessions.stream().map(this::toListItem).toList();
    }

    public SessionListItem createTask(String title, Lifetime lifetime) {
        Instant now = Instant.now();
        String id = "task-" + UUID.randomUUID();
        String resolvedTitle = title == null || title.isBlank() ? defaultTitle(id) : title.strip();
        Duration ttl = lifetime == Lifetime.EPHEMERAL ? Duration.ofMinutes(config.contextTtlMinutes()) : null;
        Session session = new Session(id, SessionKind.TASK, SessionStatus.ACTIVE, lifetime, ttl, resolvedTitle, null,
                null, now, now, now, null, null, List.of());
        store.save(session);
        return toListItem(session);
    }

    public SessionListItem requireOpen(String id) {
        Session session = store.find(id)
                .filter(found -> found.status() != SessionStatus.CLOSED && !isInternal(found))
                .orElseThrow(() -> new UnknownSessionException(id));
        return toListItem(session);
    }

    public SessionContextItem context(String id) {
        Session session = store.find(id)
                .filter(found -> found.status() != SessionStatus.CLOSED && !isInternal(found))
                .orElseThrow(() -> new UnknownSessionException(id));
        return toContext(session);
    }

    public SessionMessagesPage messages(String id, Integer before, Integer limit) {
        Session session = store.find(id)
                .filter(found -> found.status() != SessionStatus.CLOSED && !isInternal(found))
                .orElseThrow(() -> new UnknownSessionException(id));
        return transcript.page(session.id(), before, limit);
    }

    public void close(String id) {
        Session session = store.findRecorded(id)
                .orElseThrow(() -> new UnknownSessionException(id));
        if (session.status() == SessionStatus.CLOSED || isInternal(session)) {
            throw new UnknownSessionException(id);
        }
        if (isMain(session)) {
            throw new MainSessionCloseException();
        }
        Instant now = Instant.now();
        transcripts.archiveMessages(session.id());
        ledgers.clear(session.id());
        permissions.endConversation(session.id());
        permissions.closeSession(session.id());
        mailbox.closeSession(session.id());
        store.save(session.closed("owner", now));
    }

    public List<SessionListItem> openForSelector() {
        return list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED);
    }

    public static Lifetime parseLifetime(String value) {
        if (value == null || value.isBlank()) {
            return Lifetime.PERSISTENT;
        }
        return switch (value.strip().toLowerCase(Locale.ROOT)) {
            case "persistent" -> Lifetime.PERSISTENT;
            case "ephemeral" -> Lifetime.EPHEMERAL;
            default -> throw new IllegalArgumentException("lifetime must be persistent or ephemeral.");
        };
    }

    public static SessionStatus parseStatusFilter(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("status is required.");
        }
        return switch (value.strip().toUpperCase(Locale.ROOT)) {
            case "ACTIVE" -> SessionStatus.ACTIVE;
            case "SUSPENDED" -> SessionStatus.SUSPENDED;
            case "CLOSED" -> SessionStatus.CLOSED;
            default -> throw new IllegalArgumentException("status must be ACTIVE, SUSPENDED or CLOSED.");
        };
    }

    private SessionListItem toListItem(Session session) {
        int percent = contextPercent(session.id());
        return new SessionListItem(
                session.id(),
                displayTitle(session),
                session.kind(),
                session.status(),
                session.lifetime(),
                SessionLifecycle.idleText(Duration.between(session.lastActivityAt(), Instant.now())),
                bindingLines(session),
                percent);
    }

    private SessionContextItem toContext(Session session) {
        Optional<SessionCompactionTracker.SessionSnapshot> snapshot = compaction.snapshot(session.id());
        int used = snapshot
                .map(SessionCompactionTracker.SessionSnapshot::tokensInWindow)
                .orElseGet(() -> estimateTokens(session.id()));
        int limit = snapshot
                .map(SessionCompactionTracker.SessionSnapshot::windowLimit)
                .filter(value -> value > 0)
                .orElse(ownerContextWindow);
        int percent = limit <= 0 ? 0 : Math.min(100, used * 100 / limit);
        int compactions = snapshot
                .map(SessionCompactionTracker.SessionSnapshot::compactionCount)
                .orElse(0);
        Instant lastCompaction = snapshot
                .map(SessionCompactionTracker.SessionSnapshot::lastCompactionAt)
                .orElse(null);
        Duration idle = Duration.between(session.lastActivityAt(), Instant.now());
        return new SessionContextItem(
                session.id(),
                displayTitle(session),
                session.kind(),
                session.status(),
                session.lifetime(),
                used,
                limit,
                percent,
                compactions,
                lastCompaction,
                SessionLifecycle.idleText(idle));
    }

    private int contextPercent(String memoryId) {
        Optional<SessionCompactionTracker.SessionSnapshot> snapshot = compaction.snapshot(memoryId);
        int used = snapshot
                .map(SessionCompactionTracker.SessionSnapshot::tokensInWindow)
                .orElseGet(() -> estimateTokens(memoryId));
        int limit = snapshot
                .map(SessionCompactionTracker.SessionSnapshot::windowLimit)
                .filter(value -> value > 0)
                .orElse(ownerContextWindow);
        return limit <= 0 ? 0 : Math.min(100, used * 100 / limit);
    }

    private int estimateTokens(String memoryId) {
        return transcripts.getMessages(memoryId).stream()
                .mapToInt(message -> message.toString().length() / 4 + 1)
                .sum();
    }

    private static List<String> bindingLines(Session session) {
        if (session.bindings().isEmpty()) {
            return List.of("unbound");
        }
        return session.bindings().stream().map(OwnerSessions::bindingLine).toList();
    }

    private static String bindingLine(SessionBinding binding) {
        if (binding.threadId() == null || binding.threadId().isBlank()) {
            return binding.providerId() + ':' + binding.chatId();
        }
        return binding.providerId() + ':' + binding.chatId() + "/thread:" + binding.threadId();
    }

    private static String displayTitle(Session session) {
        return session.title() == null ? session.id() : session.title();
    }

    private static String defaultTitle(String id) {
        String tail = id.length() > 13 ? id.substring(0, 13) : id;
        return "Task " + tail;
    }

    static boolean isMain(Session session) {
        return session.kind() == SessionKind.MAIN || ConversationId.SHARED.equals(session.id())
                || ConversationId.REST.equals(session.id());
    }

    private static boolean isInternal(Session session) {
        return session.kind() == SessionKind.CREW || session.kind() == SessionKind.SYSTEM;
    }

    /** The main session cannot be closed through the owner API. */
    public static final class MainSessionCloseException extends IllegalStateException {

        public MainSessionCloseException() {
            super(MAIN_CANNOT_CLOSE);
        }
    }
}
