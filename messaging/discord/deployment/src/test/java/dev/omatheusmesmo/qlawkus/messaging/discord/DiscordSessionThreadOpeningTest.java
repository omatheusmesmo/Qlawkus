package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.messaging.session.NativeThreadSessionSupport.NewSessionPlace;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import discord4j.common.util.Snowflake;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.entity.Message;
import discord4j.core.object.entity.channel.ThreadChannel;
import discord4j.core.spec.StartThreadFromMessageSpec;
import discord4j.discordjson.json.MessageCreateRequest;
import discord4j.discordjson.json.MessageData;
import discord4j.rest.RestClient;
import discord4j.rest.entity.RestChannel;
import reactor.core.publisher.Mono;

class DiscordSessionThreadOpeningTest {

    private static final long PARENT_CHANNEL = 42L;
    private static final long THREAD_CHANNEL = 9001L;

    @Test
    void startThreadFromStarterUsesTheTaskTitleAsTheThreadName() {
        Message starter = mock(Message.class);
        ThreadChannel thread = mock(ThreadChannel.class);
        when(starter.startThread(any(StartThreadFromMessageSpec.class))).thenReturn(Mono.just(thread));

        InMemorySessionStore store = new InMemorySessionStore();
        DiscordSessionThreads sessions = new DiscordSessionThreads(store, new DiscordCrewSessions(store));

        ThreadChannel opened = sessions.startThreadFromStarter(starter, DiscordSessionThreads.threadName("Payroll Q4")).block();

        assertEquals(thread, opened);
        verify(starter).startThread(any(StartThreadFromMessageSpec.class));
    }

    @Test
    void finishOpenedThreadCachesBindingAndPostsTheOpeningLine() {
        InMemorySessionStore store = new InMemorySessionStore();
        DiscordSessionThreads sessions = new DiscordSessionThreads(store, new DiscordCrewSessions(store));
        GatewayDiscordClient gateway = mock(GatewayDiscordClient.class);
        RestClient rest = mock(RestClient.class);
        RestChannel threadRest = mock(RestChannel.class);
        when(gateway.getRestClient()).thenReturn(rest);
        when(rest.getChannelById(Snowflake.of(THREAD_CHANNEL))).thenReturn(threadRest);
        when(threadRest.createMessage(any(MessageCreateRequest.class))).thenReturn(Mono.just(mock(MessageData.class)));

        Optional<NewSessionPlace> place = sessions.finishOpenedThread(
                gateway, String.valueOf(PARENT_CHANNEL), String.valueOf(THREAD_CHANNEL), "Payroll");

        assertTrue(place.isPresent());
        assertEquals(
                new SessionBinding("discord", String.valueOf(PARENT_CHANNEL), String.valueOf(THREAD_CHANNEL)),
                place.get().binding());
        assertTrue(sessions.boundTaskContext(String.valueOf(THREAD_CHANNEL)).orElseThrow().contains("Payroll"));
        verify(threadRest).createMessage(any(MessageCreateRequest.class));
    }

    @Test
    void threadNameAndOpeningLineStayWithinDiscordLimits() {
        String longTitle = "x".repeat(120);
        assertEquals(90, DiscordSessionThreads.threadName(longTitle).length());
        assertTrue(DiscordSessionThreads.sessionOpeningLine("Billing").contains("Billing"));
    }
}
