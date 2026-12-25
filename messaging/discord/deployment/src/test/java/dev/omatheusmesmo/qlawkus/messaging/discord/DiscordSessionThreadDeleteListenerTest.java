package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.brand.BrandTokens;
import dev.omatheusmesmo.qlawkus.messaging.MediaDownloader;
import dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import discord4j.common.util.Snowflake;
import discord4j.core.event.domain.thread.ThreadChannelDeleteEvent;
import discord4j.core.object.entity.channel.ThreadChannel;

class DiscordSessionThreadDeleteListenerTest {

    private static final String PARENT = "42";
    private static final String THREAD = "9001";

    @Test
    void handleThreadChannelDeleteClearsTheBinding() {
        InMemorySessionStore store = new InMemorySessionStore();
        Instant now = Instant.parse("2026-12-10T12:00:00Z");
        store.save(new Session("task-1", SessionKind.TASK, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null, "Billing",
                null, null, now, now, now, null, null,
                List.of(new SessionBinding("discord", PARENT, THREAD))));

        DiscordProviderAdapter adapter = DiscordTestSessions.adapter(
                mock(DiscordConfig.class),
                mock(MediaDownloader.class),
                mock(MessagingOrchestrator.class),
                mock(DiscordSlashCommandRegistrar.class),
                mock(MessagingAuthService.class),
                new BrandTokens("Qlawkus", "#000", "#000", "#000", Optional.empty(), ""),
                mock(DiscordPresence.class),
                mock(DiscordSlashCommands.class),
                mock(DiscordAppEmojis.class),
                store);

        ThreadChannel thread = mock(ThreadChannel.class);
        when(thread.getId()).thenReturn(Snowflake.of(Long.parseLong(THREAD)));
        when(thread.getParentId()).thenReturn(Optional.of(Snowflake.of(Long.parseLong(PARENT))));
        ThreadChannelDeleteEvent event = mock(ThreadChannelDeleteEvent.class);
        when(event.getChannel()).thenReturn(thread);

        adapter.handleThreadChannelDelete(event).block();

        Session still = store.findRecorded("task-1").orElseThrow();
        assertTrue(still.bindings().isEmpty());
    }
}
