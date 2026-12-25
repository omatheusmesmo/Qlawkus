package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import discord4j.common.util.Snowflake;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.entity.Message;
import discord4j.core.object.entity.channel.ThreadChannel;
import discord4j.core.spec.MessageEditSpec;
import discord4j.core.spec.ThreadChannelEditSpec;
import discord4j.rest.http.client.ClientException;
import discord4j.rest.json.response.ErrorResponse;
import reactor.core.publisher.Mono;

class DiscordProgressArchivedThreadTest {

    @Test
    void anEmptyEditIsSkipped() {
        GatewayDiscordClient gateway = mock(GatewayDiscordClient.class);
        DiscordProgressEdits edits = new DiscordProgressEdits(gateway);

        edits.edit("9001", "99", "   ");

        verify(gateway, never()).getMessageById(any(), any());
    }

    @Test
    void discordArchiveError50083UnarchivesTheThreadAndRetriesTheEditOnce() {
        GatewayDiscordClient gateway = mock(GatewayDiscordClient.class);
        ThreadChannel thread = mock(ThreadChannel.class);
        when(thread.edit(any(ThreadChannelEditSpec.class))).thenReturn(Mono.just(thread));
        when(gateway.getChannelById(Snowflake.of(9001L))).thenReturn(Mono.just(thread));

        Message message = mock(Message.class);
        ClientException archived = mock(ClientException.class);
        ErrorResponse error = mock(ErrorResponse.class);
        when(error.getFields()).thenReturn(Map.of("code", "50083"));
        when(archived.getErrorResponse()).thenReturn(Optional.of(error));
        when(message.edit(any(MessageEditSpec.class)))
                .thenReturn(Mono.error(archived))
                .thenReturn(Mono.just(mock(Message.class)));
        when(gateway.getMessageById(Snowflake.of(9001L), Snowflake.of(991L))).thenReturn(Mono.just(message));

        DiscordProgressEdits edits = new DiscordProgressEdits(gateway);
        edits.edit("9001", "991", "still working");

        verify(thread, times(1)).edit(any(ThreadChannelEditSpec.class));
        verify(message, times(2)).edit(any(MessageEditSpec.class));
    }
}
