package dev.omatheusmesmo.qlawkus.messaging.discord;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DiscordCrewSessionsTest {

    @Test
    void parentChannelForThreadReversesTheThreadMapping() {
        DiscordCrewSessions sessions = new DiscordCrewSessions();
        sessions.remember("7f3a", new DiscordCrewSessions.Session("42", "99", Optional.of("777")));

        assertEquals(Optional.of("42"), sessions.parentChannelForThread("777"));
        assertEquals(Optional.empty(), sessions.parentChannelForThread("other"));
    }
}
