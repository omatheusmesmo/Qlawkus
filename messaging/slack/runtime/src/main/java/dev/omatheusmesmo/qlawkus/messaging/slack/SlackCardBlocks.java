package dev.omatheusmesmo.qlawkus.messaging.slack;

import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.brand.BrandTokens;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;
import dev.omatheusmesmo.qlawkus.messaging.card.CardTextRenderer;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds a system card as Block Kit inside a legacy attachment, whose colour bar shows the card's state in
 * notifications. Every text from the model or a tool is escaped for mrkdwn, so it cannot mention a channel,
 * link or format the message. The card has no buttons: a press needs an interactivity endpoint, which the
 * adapter does not have yet, so the commands are written out as text.
 */
final class SlackCardBlocks {

    private static final String ZERO_WIDTH_SPACE = "​";
    private static final String NEUTRALISED_MARKERS = "*_~`";

    private SlackCardBlocks() {
    }

    static List<SlackApiClient.Attachment> attachments(MessageCard card, BrandTokens brand) {
        List<SlackBlock> blocks = new ArrayList<>();
        blocks.add(SlackBlock.header(mark(card.state()) + " " + card.title()));
        card.lines().forEach(line -> blocks.add(SlackBlock.section(escape(line.value()))));
        if (!card.fields().isEmpty()) {
            blocks.add(SlackBlock.fields(card.fields().stream()
                    .map(field -> CardTextRenderer.markPrefix(field) + "*" + escape(field.label()) + "*\n"
                            + escape(field.value().value()))
                    .toList()));
        }
        List<String> context = new ArrayList<>();
        card.progress().ifPresent(progress -> context.add(escape(BrandMarks.progress(progress.done(), progress.total()))));
        card.footer().ifPresent(footer -> context.add(escape(footer)));
        if (!context.isEmpty()) {
            blocks.add(SlackBlock.context(context));
        }
        List<String> commands = card.actions().stream().map(CardAction::command).filter(command -> !command.isEmpty())
                .toList();
        if (!commands.isEmpty()) {
            blocks.add(SlackBlock.section(escape("Reply " + String.join(" or ", commands) + ".")));
        }
        return List.of(new SlackApiClient.Attachment(colour(card.state(), brand), blocks));
    }

    static String fallbackText(MessageCard card) {
        return CardTextRenderer.render(card, MessagingFormat.SLACK_MARKDOWN);
    }

    static String colour(CardState state, BrandTokens brand) {
        return switch (state) {
            case WORKING, WAITING -> brand.accent();
            case DONE -> brand.positive();
            case NEEDS_YOU, FAILED -> brand.attention();
        };
    }

    static String escape(String text) {
        StringBuilder escaped = new StringBuilder(text.length() * 2);
        for (char character : text.toCharArray()) {
            switch (character) {
                case '&' -> escaped.append("&amp;");
                case '<' -> escaped.append("&lt;");
                case '>' -> escaped.append("&gt;");
                default -> escaped.append(character);
            }
            if (NEUTRALISED_MARKERS.indexOf(character) >= 0) {
                escaped.append(ZERO_WIDTH_SPACE);
            }
        }
        return escaped.toString();
    }

    private static String mark(CardState state) {
        return switch (state) {
            case WORKING -> BrandMarks.WORKING;
            case DONE -> BrandMarks.DONE;
            case NEEDS_YOU -> BrandMarks.NEEDS_YOU;
            case FAILED -> BrandMarks.FAILED;
            case WAITING -> BrandMarks.WAITING;
        };
    }
}
