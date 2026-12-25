package dev.omatheusmesmo.qlawkus.messaging.format;

import jakarta.enterprise.context.ApplicationScoped;

import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;

@ApplicationScoped
public class DiscordMarkdownFormatter implements MessageFormatter {

    @Override
    public MessagingFormat format() {
        return MessagingFormat.DISCORD_MARKDOWN;
    }

    @Override
    public String format(String text) {
        if (text == null) {
            return "";
        }
        return MarkdownTables.flatten(text);
    }
}
