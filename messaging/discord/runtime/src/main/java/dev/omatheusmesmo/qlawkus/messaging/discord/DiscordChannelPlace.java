package dev.omatheusmesmo.qlawkus.messaging.discord;

import java.util.Optional;

import discord4j.common.util.Snowflake;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.entity.channel.ThreadChannel;

/** Maps a Discord channel id to the parent chat and optional thread id the orchestrator should use. */
final class DiscordChannelPlace {

    record Resolved(String parentChatId, Optional<String> threadId) {
    }

    private DiscordChannelPlace() {
    }

    static Resolved resolve(GatewayDiscordClient gateway, String channelId) {
        return gateway.getChannelById(Snowflake.of(channelId))
                .ofType(ThreadChannel.class)
                .map(thread -> new Resolved(thread.getParentId().map(Snowflake::asString).orElse(channelId),
                        Optional.of(channelId)))
                .blockOptional()
                .orElseGet(() -> new Resolved(channelId, Optional.empty()));
    }
}
