package dev.omatheusmesmo.qlawkus.messaging.slack;

import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.brand.BrandTokens;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;
import dev.omatheusmesmo.qlawkus.messaging.card.CardTextRenderer;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds a system card as Block Kit inside a legacy attachment, whose colour bar shows the card's state in
 * notifications. Every text from the model or a tool is escaped for mrkdwn, so it cannot mention a channel,
 * link or format the message. With buttons on, the card's actions are one {@code actions} block whose presses the
 * interactivity endpoint verifies; with them off (no signing secret to verify a press with) the commands are
 * written out as text.
 */
final class SlackCardBlocks {

    private static final int MAX_LABEL = 75;
    private static final int MAX_PAYLOAD = 255;

    private SlackCardBlocks() {
    }

    static List<SlackApiClient.Attachment> attachments(MessageCard card, BrandTokens brand) {
        return attachments(card, brand, false);
    }

    static List<SlackApiClient.Attachment> attachments(MessageCard card, BrandTokens brand, boolean buttons) {
        List<SlackBlock> blocks = new ArrayList<>();
        blocks.add(SlackBlock.header(mark(card.state()) + " " + card.title()));
        card.lines().forEach(line -> blocks.add(SlackBlock.section(escape(line.value()))));
        if (!card.fields().isEmpty()) {
            blocks.add(SlackBlock.fields(card.fields().stream()
                    .map(field -> CardTextRenderer.markPrefix(field) + "*" + escape(field.label()) + "*\n"
                            + escape(field.value().value()))
                    .toList()));
        }
        List<String> commands = card.actions().stream().map(CardAction::command).filter(command -> !command.isEmpty())
                .toList();
        List<String> context = new ArrayList<>();
        card.progress().ifPresent(progress -> context.add(escape(BrandMarks.progress(progress.done(), progress.total()))));
        card.footer().filter(footer -> buttons || !CardTextRenderer.footerNamedByCommand(footer, commands))
                .ifPresent(footer -> context.add(escape(footer)));
        if (!context.isEmpty()) {
            blocks.add(SlackBlock.context(context));
        }
        if (buttons) {
            List<SlackBlock.Button> pressable = buttons(card);
            if (!pressable.isEmpty()) {
                blocks.add(SlackBlock.actions(pressable));
            }
        } else if (!commands.isEmpty()) {
            blocks.add(SlackBlock.section(escape(CardTextRenderer.replyLine(commands, card.language()))));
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
        return CardTextRenderer.escapeSlack(text);
    }

    private static List<SlackBlock.Button> buttons(MessageCard card) {
        return card.actions().stream()
                .filter(action -> !action.payload().isEmpty() && action.payload().length() <= MAX_PAYLOAD)
                .map(action -> SlackBlock.Button.of(label(action.label()), action.payload(), style(action.tone())))
                .toList();
    }

    private static String label(String label) {
        return label.length() <= MAX_LABEL ? label : label.substring(0, MAX_LABEL);
    }

    private static String style(CardTone tone) {
        return switch (tone) {
            case POSITIVE -> "primary";
            case NEGATIVE -> "danger";
            default -> null;
        };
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
