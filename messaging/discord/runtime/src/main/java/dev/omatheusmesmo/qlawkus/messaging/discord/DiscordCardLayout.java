package dev.omatheusmesmo.qlawkus.messaging.discord;

import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.card.CardField;
import dev.omatheusmesmo.qlawkus.card.CardText;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;
import dev.omatheusmesmo.qlawkus.messaging.card.CardTextRenderer;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Breaks a {@link MessageCard} into Discord Components V2 text blocks: a bold title line, body lines, field
 * groups, progress and footer, each escaped for Discord markdown.
 */
final class DiscordCardLayout {

    private DiscordCardLayout() {
    }

    static List<String> blocks(MessageCard card, UnaryOperator<String> marks) {
        List<String> blocks = new ArrayList<>();
        String titleLine = CardTextRenderer.mark(card.state()) + " **" + escape(card.title()) + "**";
        blocks.add(marks.apply(titleLine));
        card.lines().forEach(line -> blocks.add(escape(line)));
        card.fields().forEach(field -> blocks.add(fieldBlock(field)));
        card.progress().ifPresent(progress ->
                blocks.add(escape(BrandMarks.progress(progress.done(), progress.total()))));
        card.footer().ifPresent(footer -> blocks.add("_" + escape(footer) + "_"));
        return blocks;
    }

    private static String fieldBlock(CardField field) {
        return "**" + escape(field.label()) + "**\n" + escape(field.value());
    }

    private static String escape(CardText text) {
        return escape(text.value());
    }

    private static String escape(String text) {
        StringBuilder escaped = new StringBuilder(text.length() * 2);
        for (char character : text.toCharArray()) {
            if ("\\*_~|`>#[]()".indexOf(character) >= 0) {
                escaped.append('\\');
            }
            escaped.append(character);
        }
        return escaped.toString();
    }
}
