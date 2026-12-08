package dev.omatheusmesmo.qlawkus.messaging.discord;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.card.CardField;
import dev.omatheusmesmo.qlawkus.card.CardText;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.card.CardTextRenderer;

/**
 * Breaks a {@link MessageCard} into the three Discord Components V2 text blocks of a card: a header (the mark,
 * the bold title and the progress bar), one body (the lines, then the fields, a field with a state opening with
 * its mark) and a footer drawn as Discord's small grey subtext. Every value is escaped for Discord markdown.
 */
final class DiscordCardLayout {

    record Blocks(String header, Optional<String> body, Optional<String> footer) {
    }

    private DiscordCardLayout() {
    }

    static Blocks blocks(MessageCard card, UnaryOperator<String> marks) {
        StringBuilder header = new StringBuilder(CardTextRenderer.mark(card.state()))
                .append(" **").append(escape(card.title())).append("**");
        card.progress().ifPresent(
                progress -> header.append('\n').append(escape(BrandMarks.progress(progress.done(), progress.total()))));
        List<String> body = new ArrayList<>();
        card.lines().forEach(line -> body.add(escape(line)));
        card.fields().forEach(field -> body.add(fieldLine(field)));
        return new Blocks(marks.apply(header.toString()),
                body.isEmpty() ? Optional.empty() : Optional.of(marks.apply(String.join("\n", body))),
                card.footer().map(footer -> "-# " + escape(footer)));
    }

    private static String fieldLine(CardField field) {
        if (field.mark().isPresent()) {
            return CardTextRenderer.markPrefix(field) + "**" + escape(field.label()) + "** " + escape(field.value());
        }
        return "**" + escape(field.label()) + "**: " + escape(field.value());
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
