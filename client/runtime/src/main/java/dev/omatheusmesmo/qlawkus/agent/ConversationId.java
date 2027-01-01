package dev.omatheusmesmo.qlawkus.agent;

import java.time.Instant;
import java.util.Optional;

/**
 * Stable chat-memory identifiers. A single shared conversation gives the owner
 * continuity across every interface (Discord, Telegram, REST), so a message in
 * one channel can be continued in another.
 */
public final class ConversationId {

    /** The owner's shared conversation, used by all user-facing entry points when sharing is on. */
    public static final String SHARED = "qlawkus-shared";

    /** Internal agent reflections (e.g. startup), kept out of the user thread. */
    public static final String SYSTEM = "qlawkus-system";

    /** The heartbeat turn, cleared around each run and kept out of post-turn extraction. */
    public static final String HEARTBEAT = "qlawkus-heartbeat";

    /**
     * Prefix of the conversation of one webhook trigger. Like a crew worker's it is unattended, emptied around
     * each run, and nothing said in it is learned or archived.
     */
    public static final String TRIGGER_PREFIX = "qlawkus-trigger-";

    /** Isolated conversation for the REST API when shared context is disabled. */
    public static final String REST = "qlawkus-rest";

    /**
     * Prefix of a crew worker's conversation. Like the heartbeat it is unattended and emptied around its
     * run, and nothing said in it is learned, journaled or archived.
     */
    public static final String CREW_PREFIX = "qlawkus-crew-";

    /**
     * Prefix of a conversation moved out of the window by a reset. The window never reads it again; it stays
     * only so the nightly journal can still consolidate the day it belongs to.
     */
    public static final String ARCHIVED_PREFIX = "qlawkus-archived-";

    private static final int CREW_ID_LENGTH = 16;

    private ConversationId() {
    }

    /** The conversation of one worker of one crew. */
    public static String crew(String crewId, String worker) {
        return CREW_PREFIX + crewId + "-" + worker;
    }

    /** Whether {@code memoryId} is a crew worker's conversation. */
    public static boolean isCrew(String memoryId) {
        return memoryId != null && memoryId.startsWith(CREW_PREFIX);
    }

    /** The conversation of one named webhook trigger. */
    public static String trigger(String name) {
        return TRIGGER_PREFIX + name;
    }

    /** Whether {@code memoryId} is a webhook trigger conversation. */
    public static boolean isTrigger(String memoryId) {
        return memoryId != null && memoryId.startsWith(TRIGGER_PREFIX);
    }

    /** Whether nobody watches {@code memoryId}: a crew worker, the heartbeat or a webhook trigger. */
    public static boolean isUnattended(String memoryId) {
        return HEARTBEAT.equals(memoryId) || isCrew(memoryId) || isTrigger(memoryId);
    }

    /** The crew a worker conversation belongs to, or {@code null} when {@code memoryId} is not one. */
    public static String crewId(String memoryId) {
        if (!isCrew(memoryId) || memoryId.length() < CREW_PREFIX.length() + CREW_ID_LENGTH + 2
                || memoryId.charAt(CREW_PREFIX.length() + CREW_ID_LENGTH) != '-') {
            return null;
        }
        return memoryId.substring(CREW_PREFIX.length(), CREW_PREFIX.length() + CREW_ID_LENGTH);
    }

    /** The id {@code memoryId} is archived under when it is reset at {@code at}. */
    public static String archived(String memoryId, Instant at) {
        return ARCHIVED_PREFIX + at.toEpochMilli() + "-" + memoryId;
    }

    /** Whether {@code memoryId} is an archived conversation. */
    public static boolean isArchived(String memoryId) {
        return memoryId != null && memoryId.startsWith(ARCHIVED_PREFIX);
    }

    /** When an archived conversation was archived, or empty when {@code memoryId} is not a well-formed one. */
    public static Optional<Instant> archivedAt(String memoryId) {
        if (!isArchived(memoryId)) {
            return Optional.empty();
        }
        int end = memoryId.indexOf('-', ARCHIVED_PREFIX.length());
        if (end < 0) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.ofEpochMilli(Long.parseLong(memoryId.substring(ARCHIVED_PREFIX.length(), end))));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /** The worker name of a crew worker conversation, or {@code null} when {@code memoryId} is not one. */
    public static String crewWorker(String memoryId) {
        return crewId(memoryId) == null ? null : memoryId.substring(CREW_PREFIX.length() + CREW_ID_LENGTH + 1);
    }
}
