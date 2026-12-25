package dev.omatheusmesmo.qlawkus.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;

class CrewSessionIdTest {

    @Test
    void theIdKeepsTheShapeStoredCrewsAlreadyUse() {
        assertEquals("qlawkus-crew-0123456789abcdef", CrewSessionId.of("0123456789abcdef"));
    }

    @Test
    void theCrewIdIsReadBackFromTheSessionId() {
        assertEquals(Optional.of("0123456789abcdef"), CrewSessionId.crewIdOf(CrewSessionId.of("0123456789abcdef")));
    }

    @Test
    void anIdThatIsNotACrewSessionHasNoCrewId() {
        assertEquals(Optional.empty(), CrewSessionId.crewIdOf(ConversationId.HEARTBEAT));
        assertEquals(Optional.empty(), CrewSessionId.crewIdOf(null));
    }

    @Test
    void theIdCanBeStoredByEveryBackend() {
        assertTrue(SessionIds.isStorable(CrewSessionId.of("0123456789abcdef")));
    }
}
