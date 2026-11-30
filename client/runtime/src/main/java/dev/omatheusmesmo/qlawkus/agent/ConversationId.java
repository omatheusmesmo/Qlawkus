package dev.omatheusmesmo.qlawkus.agent;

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

    /** Isolated conversation for the REST API when shared context is disabled. */
    public static final String REST = "qlawkus-rest";

    /**
     * Prefix of a crew worker's conversation. Like the heartbeat it is unattended and emptied around its
     * run, and nothing said in it is learned, journaled or archived.
     */
    public static final String CREW_PREFIX = "qlawkus-crew-";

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

    /** Whether nobody watches {@code memoryId}: a crew worker's conversation or the heartbeat. */
    public static boolean isUnattended(String memoryId) {
        return HEARTBEAT.equals(memoryId) || isCrew(memoryId);
    }

    /** The crew a worker conversation belongs to, or {@code null} when {@code memoryId} is not one. */
    public static String crewId(String memoryId) {
        if (!isCrew(memoryId) || memoryId.length() < CREW_PREFIX.length() + CREW_ID_LENGTH + 2
                || memoryId.charAt(CREW_PREFIX.length() + CREW_ID_LENGTH) != '-') {
            return null;
        }
        return memoryId.substring(CREW_PREFIX.length(), CREW_PREFIX.length() + CREW_ID_LENGTH);
    }

    /** The worker name of a crew worker conversation, or {@code null} when {@code memoryId} is not one. */
    public static String crewWorker(String memoryId) {
        return crewId(memoryId) == null ? null : memoryId.substring(CREW_PREFIX.length() + CREW_ID_LENGTH + 1);
    }
}
