package dev.omatheusmesmo.qlawkus.session;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import java.util.Optional;

/**
 * The id of the session recorded for one crew. It is the only place that applies the crew prefix to a crew id,
 * so the stored ids stay the same and no caller builds one by hand.
 */
public final class CrewSessionId {

    private CrewSessionId() {
    }

    /** The session id of the crew {@code crewId}. */
    public static String of(String crewId) {
        return ConversationId.CREW_PREFIX + crewId;
    }

    /** The crew a session id belongs to, or empty when {@code sessionId} is not a crew's. */
    public static Optional<String> crewIdOf(String sessionId) {
        if (sessionId == null || !sessionId.startsWith(ConversationId.CREW_PREFIX)) {
            return Optional.empty();
        }
        return Optional.of(sessionId.substring(ConversationId.CREW_PREFIX.length()));
    }
}
