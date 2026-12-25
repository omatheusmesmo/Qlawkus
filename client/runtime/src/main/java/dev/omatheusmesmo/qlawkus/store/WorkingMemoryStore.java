package dev.omatheusmesmo.qlawkus.store;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import dev.langchain4j.data.message.ChatMessage;

public interface WorkingMemoryStore {

    List<ChatMessage> getMessages(String memoryId);

    void updateMessages(String memoryId, List<ChatMessage> messages);

    /** Appends trailing messages only; {@code completesTurn=false} skips post-turn learning from the append. */
    void appendMessages(String memoryId, List<ChatMessage> messages, boolean completesTurn);

    void deleteMessages(String memoryId);

    /** How long an archived conversation is kept for the journal before archiving purges it. */
    Duration ARCHIVE_RETENTION = Duration.ofDays(7);

    /**
     * Resets {@code memoryId} without losing the day: its messages move to an archived id
     * ({@link dev.omatheusmesmo.qlawkus.agent.ConversationId#archived}) that the window never reads and
     * {@link #findByDateRange} still does. Also purges archives older than {@link #ARCHIVE_RETENTION}.
     * Unlike {@link #deleteMessages}, which unattended conversations use because nothing they say is journaled.
     */
    void archiveMessages(String memoryId);

    /** Timestamp of the most recent message in the conversation, or null if empty. */
    Instant lastActivity(String memoryId);

    List<ChatMessage> findByDateRange(LocalDate date);

    long count();

    void purgeAll();

    /**
     * Proves this store could persist a change right now, without changing anything, because readiness
     * calls it on every poll. Throws when a write would fail: a read-only volume, a root owned by
     * another uid, a read-only database session, or a missing table privilege.
     */
    void verifyWritable();
}
