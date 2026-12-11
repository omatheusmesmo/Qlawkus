package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.session.NativeThreadSessionSupport.NewSessionPlace;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import discord4j.common.util.Snowflake;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.entity.channel.ThreadChannel;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class DiscordSessionThreadTest {

    private static final String PARENT = "42";
    private static final String THREAD = "9001";

    private InMemorySessionStore store;
    private DiscordCrewSessions crewSessions;
    private DiscordSessionThreads sessions;
    private GatewayDiscordClient gateway;

    @BeforeEach
    void setUp() {
        store = new InMemorySessionStore();
        crewSessions = new DiscordCrewSessions(store);
        sessions = new DiscordSessionThreads(store, crewSessions);
        gateway = mock(GatewayDiscordClient.class);
        sessions.setGateway(gateway);
    }

    @Test
    void newWhileAlreadyInAThreadBindsThatThreadWithoutOpeningAnother() {
        ThreadChannel thread = mock(ThreadChannel.class);
        when(thread.getParentId()).thenReturn(Optional.of(Snowflake.of(PARENT)));
        when(gateway.getChannelById(Snowflake.of(THREAD))).thenReturn(Mono.just(thread));

        MessagingMessage command = MessagingMessage.text("discord", THREAD, "u", "/new Billing");
        Optional<NewSessionPlace> place = sessions.placeForNew(command, "Billing");

        assertTrue(place.isPresent());
        assertEquals(new SessionBinding("discord", PARENT, THREAD), place.get().binding());
        assertEquals(THREAD, place.get().replyChatId());
    }

    @Test
    void aMessageInABoundThreadResolvesWithTaskContext() {
        Instant now = Instant.parse("2026-12-10T12:00:00Z");
        store.save(new Session("task-1", SessionKind.TASK, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null, "Billing",
                null, null, now, now, now, null, null,
                List.of(new SessionBinding("discord", PARENT, THREAD))));
        ThreadChannel thread = mock(ThreadChannel.class);
        when(thread.getParentId()).thenReturn(Optional.of(Snowflake.of(PARENT)));
        when(gateway.getChannelById(Snowflake.of(THREAD))).thenReturn(Mono.just(thread));
        sessions.warm();

        MessagingMessage raw = MessagingMessage.text("discord", PARENT, "u", "next");
        MessagingMessage mapped = sessions.mapThreadMessage(gateway, raw, THREAD);

        assertEquals(PARENT, mapped.chatId());
        assertEquals(THREAD, mapped.threadId());
        assertEquals("next", mapped.text());
        assertTrue(mapped.context().contains("Billing"), mapped.context());
    }

    @Test
    void aDeletedThreadClearsTheBindingButLeavesTheSession() {
        Instant now = Instant.parse("2026-12-10T12:00:00Z");
        store.save(new Session("task-1", SessionKind.TASK, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null, "Billing",
                null, null, now, now, now, null, null,
                List.of(new SessionBinding("discord", PARENT, THREAD))));
        sessions.warm();

        sessions.unbindDeletedThread(PARENT, THREAD);

        Session still = store.findRecorded("task-1").orElseThrow();
        assertTrue(still.bindings().isEmpty());
        assertEquals(SessionStatus.ACTIVE, still.status());
    }
}
