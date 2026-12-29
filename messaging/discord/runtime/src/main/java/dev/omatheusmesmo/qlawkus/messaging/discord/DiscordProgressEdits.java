package dev.omatheusmesmo.qlawkus.messaging.discord;

import dev.omatheusmesmo.qlawkus.logging.FailureChain;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressSink;
import discord4j.common.util.Snowflake;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.entity.Message;
import discord4j.core.object.entity.channel.MessageChannel;
import discord4j.core.object.entity.channel.ThreadChannel;
import discord4j.core.spec.MessageCreateSpec;
import discord4j.core.spec.MessageEditSpec;
import discord4j.core.spec.ThreadChannelEditSpec;
import discord4j.rest.http.client.ClientException;

/** Tool progress edits in Discord threads, including unarchive-on-50083. */
final class DiscordProgressEdits implements ToolProgressSink {

    private static final String ARCHIVED_THREAD = "50083";

    private final GatewayDiscordClient gateway;

    DiscordProgressEdits(GatewayDiscordClient gateway) {
        this.gateway = gateway;
    }

    @Override
    public String post(String channelId, String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Message message = gateway.getChannelById(Snowflake.of(channelId))
                .ofType(MessageChannel.class)
                .flatMap(channel -> channel.createMessage(
                        MessageCreateSpec.builder().content(text).build().withFlags(Message.Flag.SUPPRESS_EMBEDS)))
                .block();
        if (message == null) {
            throw new IllegalStateException("Discord createMessage returned no message");
        }
        return message.getId().asString();
    }

    @Override
    public void edit(String channelId, String messageId, String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        editOnce(channelId, messageId, text, false);
    }

    @Override
    public void delete(String channelId, String messageId) {
        gateway.getMessageById(Snowflake.of(channelId), Snowflake.of(messageId))
                .flatMap(message -> message.delete())
                .block();
    }

    private void editOnce(String channelId, String messageId, String text, boolean unarchived) {
        try {
            gateway.getMessageById(Snowflake.of(channelId), Snowflake.of(messageId))
                    .flatMap(message -> message.edit(MessageEditSpec.builder().content(text).build()
                            .withFlags(Message.Flag.SUPPRESS_EMBEDS)))
                    .block();
        } catch (RuntimeException failure) {
            if (!unarchived && isArchivedThread(failure)) {
                try {
                    unarchiveThread(channelId);
                } catch (RuntimeException unarchiveFailure) {
                    failure.addSuppressed(unarchiveFailure);
                    throw failure;
                }
                editOnce(channelId, messageId, text, true);
                return;
            }
            throw failure;
        }
    }

    private static boolean isArchivedThread(Throwable failure) {
        return FailureChain.first(failure, ClientException.class)
                .flatMap(rejected -> rejected.getErrorResponse())
                .map(response -> response.getFields())
                .map(fields -> ARCHIVED_THREAD.equals(String.valueOf(fields.get("code"))))
                .orElse(false);
    }

    private void unarchiveThread(String threadChannelId) {
        gateway.getChannelById(Snowflake.of(threadChannelId))
                .ofType(ThreadChannel.class)
                .flatMap(thread -> thread.edit(ThreadChannelEditSpec.builder().archived(false).build()))
                .block();
    }
}
