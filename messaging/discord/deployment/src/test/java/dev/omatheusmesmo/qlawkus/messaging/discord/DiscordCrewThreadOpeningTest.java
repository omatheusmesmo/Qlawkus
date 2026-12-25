package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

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

class DiscordCrewThreadOpeningTest {

    private static final int DISCORD_NONCE_LIMIT = 25;

    private final RestChannel threadChannel = mock(RestChannel.class);

    private final DiscordCrewSessions sessions = new DiscordCrewSessions(new InMemorySessionStore());

    @Test
    void theOpeningLineCarriesANonceDiscordAccepts() {
        when(threadChannel.createMessage(any(MessageCreateRequest.class)))
                .thenReturn(Mono.just(mock(MessageData.class)));

        sessions.attachThread(gatewayThatOpensThread("777"), "42", "99", "Research", "7f3a", "Started");

        ArgumentCaptor<MessageCreateRequest> sent = ArgumentCaptor.forClass(MessageCreateRequest.class);
        verify(threadChannel).createMessage(sent.capture());
        assertTrue(String.valueOf(sent.getValue().nonce().get()).length() <= DISCORD_NONCE_LIMIT);
    }

    @Test
    void anOpenThreadStaysBoundToItsCrewWhenTheOpeningLineFails() {
        when(threadChannel.createMessage(any(MessageCreateRequest.class)))
                .thenReturn(Mono.error(new IllegalStateException("refused")));

        sessions.attachThread(gatewayThatOpensThread("777"), "42", "99", "Research", "7f3a", "Started");

        assertEquals(Optional.of("7f3a"), sessions.crewForThread("777"));
    }

    private GatewayDiscordClient gatewayThatOpensThread(String threadId) {
        ThreadChannel thread = mock(ThreadChannel.class);
        when(thread.getId()).thenReturn(Snowflake.of(threadId));
        Message card = mock(Message.class);
        when(card.startThread(any(StartThreadFromMessageSpec.class))).thenReturn(Mono.just(thread));
        RestClient rest = mock(RestClient.class);
        when(rest.getChannelById(Snowflake.of(threadId))).thenReturn(threadChannel);
        GatewayDiscordClient gateway = mock(GatewayDiscordClient.class);
        when(gateway.getMessageById(Snowflake.of("42"), Snowflake.of("99"))).thenReturn(Mono.just(card));
        when(gateway.getRestClient()).thenReturn(rest);
        return gateway;
    }
}
