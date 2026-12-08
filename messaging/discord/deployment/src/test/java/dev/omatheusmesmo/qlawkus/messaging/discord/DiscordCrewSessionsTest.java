package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;

import org.junit.jupiter.api.Test;

class DiscordCrewSessionsTest {

    @Test
    void parentChannelForThreadReversesTheThreadMapping() {
        DiscordCrewSessions sessions = new DiscordCrewSessions();
        sessions.remember("7f3a", new DiscordCrewSessions.Session("42", "99", Optional.of("777")));

        assertEquals(Optional.of("42"), sessions.parentChannelForThread("777"));
        assertEquals(Optional.empty(), sessions.parentChannelForThread("other"));
    }

    @Test
    void theThreadOfAFinishedCrewIsRememberedUntilNewerCrewsPushItOut() {
        DiscordCrewSessions sessions = new DiscordCrewSessions();
        sessions.remember("first", new DiscordCrewSessions.Session("42", "1", Optional.of("thread-first")));

        assertEquals(Optional.of("first"), sessions.crewForThread("thread-first"));

        for (int crew = 0; crew < DiscordCrewSessions.MAX_SESSIONS; crew++) {
            sessions.remember("crew-" + crew, new DiscordCrewSessions.Session("42", "m" + crew,
                    Optional.of("thread-" + crew)));
        }

        assertEquals(Optional.empty(), sessions.crewForThread("thread-first"));
        assertEquals(Optional.of("crew-0"), sessions.crewForThread("thread-0"));
    }
}
