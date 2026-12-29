package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import discord4j.common.util.Snowflake;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.entity.Message;
import discord4j.core.object.entity.channel.TextChannel;
import discord4j.core.spec.MessageCreateSpec;
import discord4j.core.spec.MessageEditSpec;
import reactor.core.publisher.Mono;

/** Discord opens every address in a message to draw its preview, and the progress shows what a tool was called with. */
class DiscordProgressPreviewTest {

    private static final String LINE = "fetchUrl https://example.com/audit?k=example-key";

    private final GatewayDiscordClient gateway = mock(GatewayDiscordClient.class);
    private final Message message = mock(Message.class);
    private final DiscordProgressEdits edits = new DiscordProgressEdits(gateway);

    @Test
    void aNewProgressMessageHasNoPreview() {
        TextChannel channel = mock(TextChannel.class);
        when(gateway.getChannelById(Snowflake.of("42"))).thenReturn(Mono.just(channel));
        when(channel.createMessage(any(MessageCreateSpec.class))).thenReturn(Mono.just(message));
        when(message.getId()).thenReturn(Snowflake.of("7"));

        assertEquals("7", edits.post("42", LINE));

        ArgumentCaptor<MessageCreateSpec> sent = ArgumentCaptor.forClass(MessageCreateSpec.class);
        verify(channel).createMessage(sent.capture());
        assertEquals(LINE, sent.getValue().content().get());
        assertEquals(List.of(Message.Flag.SUPPRESS_EMBEDS), sent.getValue().flagsOrElse(List.of()));
    }

    @Test
    void anEditedProgressMessageHasNoPreview() {
        when(gateway.getMessageById(Snowflake.of("42"), Snowflake.of("7"))).thenReturn(Mono.just(message));
        when(message.edit(any(MessageEditSpec.class))).thenReturn(Mono.just(message));

        edits.edit("42", "7", LINE);

        ArgumentCaptor<MessageEditSpec> sent = ArgumentCaptor.forClass(MessageEditSpec.class);
        verify(message).edit(sent.capture());
        assertEquals(List.of(Message.Flag.SUPPRESS_EMBEDS), sent.getValue().flagsOrElse(List.of()));
    }
}
