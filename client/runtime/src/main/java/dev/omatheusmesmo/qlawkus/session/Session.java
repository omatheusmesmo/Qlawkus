package dev.omatheusmesmo.qlawkus.session;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * One conversation: what it is, its state, and where it is attached. A session id is the chat memory id its
 * transcript is stored under, so the transcript stays in the working memory store and this record carries
 * only the facts about it.
 *
 * <p>
 * Every instant is truncated to microseconds, the precision PostgreSQL keeps, so a session reads back from
 * any backend equal to the one that was saved.
 *
 * @param id the chat memory id, also the file name in the markdown store
 * @param kind what the session is for
 * @param status where it is in its life
 * @param lifetime whether it expires on its own
 * @param ttl the inactivity after which an {@link Lifetime#EPHEMERAL} session is dropped; ignored otherwise
 * @param title a short label the owner can recognise, or {@code null}
 * @param summary the persisted summary a resume starts from, or {@code null}
 * @param summaryAt when the summary was written, or {@code null}
 * @param createdAt when the session was created
 * @param lastActivityAt when the last turn happened
 * @param updatedAt when any field last changed; the backends keep the newer copy of a session by it
 * @param closedAt when it was closed, or {@code null}
 * @param closeReason why it was closed, or {@code null}
 * @param bindings the chats and threads it is attached to
 */
public record Session(
        String id,
        SessionKind kind,
        SessionStatus status,
        Lifetime lifetime,
        Duration ttl,
        String title,
        String summary,
        Instant summaryAt,
        Instant createdAt,
        Instant lastActivityAt,
        Instant updatedAt,
        Instant closedAt,
        String closeReason,
        List<SessionBinding> bindings) {

    /** The most recently active session first, then by id, so a listing is stable. */
    public static final Comparator<Session> MOST_RECENT_FIRST = Comparator
            .comparing(Session::lastActivityAt).reversed()
            .thenComparing(Session::id);

    public Session {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("a session needs an id");
        }
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(lifetime, "lifetime");
        summaryAt = micros(summaryAt);
        createdAt = Objects.requireNonNull(micros(createdAt), "createdAt");
        lastActivityAt = Objects.requireNonNull(micros(lastActivityAt), "lastActivityAt");
        updatedAt = Objects.requireNonNull(micros(updatedAt), "updatedAt");
        closedAt = micros(closedAt);
        bindings = bindings == null ? List.of() : List.copyOf(bindings);
    }

    /**
     * Whether this session is attached to exactly this chat and thread; a {@code null} thread matches only a {@code null} one.
     */
    public boolean isBoundTo(String providerId, String chatId, String threadId) {
        return bindings.stream().anyMatch(binding -> binding.providerId().equals(providerId)
                && binding.chatId().equals(chatId) && Objects.equals(binding.threadId(), threadId));
    }

    /** This session after a turn at {@code now}. */
    public Session touched(Instant now) {
        return new Session(id, kind, status, lifetime, ttl, title, summary, summaryAt, createdAt, now, now,
                closedAt, closeReason, bindings);
    }

    /** This session with the summary written at {@code now} about the turns before its last pause. */
    public Session summarized(String savedSummary, Instant now) {
        return new Session(id, kind, status, lifetime, ttl, title, savedSummary, now, createdAt,
                lastActivityAt, now, closedAt, closeReason, bindings);
    }

    /** This session taking turns again from {@code now}. */
    public Session resumed(Instant now) {
        return new Session(id, kind, SessionStatus.ACTIVE, lifetime, ttl, title, summary, summaryAt, createdAt, now,
                now, closedAt, closeReason, bindings);
    }

    /** This session with no saved summary, as after a reset. */
    public Session withoutSummary(Instant now) {
        return new Session(id, kind, status, lifetime, ttl, title, null, null, createdAt, lastActivityAt, now,
                closedAt, closeReason, bindings);
    }

    /** This session closed by the owner at {@code now}; bindings are cleared. */
    public Session closed(String reason, Instant now) {
        return new Session(id, kind, SessionStatus.CLOSED, lifetime, ttl, title, summary, summaryAt, createdAt,
                lastActivityAt, now, now, reason, List.of());
    }

    /** This session with a new title. */
    public Session titled(String newTitle, Instant now) {
        return new Session(id, kind, status, lifetime, ttl, newTitle, summary, summaryAt, createdAt, lastActivityAt,
                now, closedAt, closeReason, bindings);
    }

    /** This session attached to {@code binding}, replacing any binding for the same place. */
    public Session withBinding(SessionBinding binding, Instant now) {
        List<SessionBinding> next = new ArrayList<>(bindings);
        next.removeIf(existing -> existing.providerId().equals(binding.providerId())
                && existing.chatId().equals(binding.chatId())
                && Objects.equals(existing.threadId(), binding.threadId()));
        next.add(binding);
        return new Session(id, kind, status, lifetime, ttl, title, summary, summaryAt, createdAt, lastActivityAt, now,
                closedAt, closeReason, List.copyOf(next));
    }

    /** This session no longer attached to exactly this chat and thread. */
    public Session withoutBinding(String providerId, String chatId, String threadId, Instant now) {
        List<SessionBinding> next = bindings.stream()
                .filter(binding -> !(binding.providerId().equals(providerId)
                        && binding.chatId().equals(chatId)
                        && Objects.equals(binding.threadId(), threadId)))
                .toList();
        return new Session(id, kind, status, lifetime, ttl, title, summary, summaryAt, createdAt, lastActivityAt, now,
                closedAt, closeReason, next);
    }

    private static Instant micros(Instant instant) {
        return instant == null ? null : instant.truncatedTo(ChronoUnit.MICROS);
    }
}
