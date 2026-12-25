package dev.omatheusmesmo.qlawkus.messaging.telegram;

import java.util.ArrayList;
import java.util.List;

import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.card.CardTextRenderer;

/**
 * Draws a {@link MessageCard} as Telegram MarkdownV2 with its actions as an inline keyboard. Every text value is
 * escaped: outside code spans the full MarkdownV2 set, and inside a field's code span only the backtick and the
 * backslash, since Telegram reads nothing else there.
 */
public final class TelegramCardRenderer {

    private static final String SPECIAL = "\\_*[]()~`>#+-=|{}.!";
    private static final String CODE_SPECIAL = "`\\";
    private static final int BUTTONS_PER_ROW = 3;

    private TelegramCardRenderer() {
    }

    public static String render(MessageCard card) {
        List<String> lines = new ArrayList<>();
        lines.add(CardTextRenderer.mark(card.state()) + " *" + escape(card.title()) + "*");
        card.lines().forEach(line -> lines.add(escape(line.value())));
        card.fields().forEach(field -> lines.add(CardTextRenderer.markPrefix(field)
                + "`" + escapeCode(field.label() + ": " + field.value().value()) + "`"));
        card.progress().ifPresent(progress -> lines.add(escape(BrandMarks.progress(progress.done(), progress.total()))));
        card.footer().ifPresent(footer -> lines.add("_" + escape(footer) + "_"));
        return String.join("\n", lines);
    }

    public static TelegramBotClient.InlineKeyboardMarkup keyboard(MessageCard card) {
        if (card.actions().isEmpty()) {
            return new TelegramBotClient.InlineKeyboardMarkup(List.of());
        }
        List<List<TelegramBotClient.InlineKeyboardButton>> rows = new ArrayList<>();
        for (int start = 0; start < card.actions().size(); start += BUTTONS_PER_ROW) {
            rows.add(card.actions().subList(start, Math.min(start + BUTTONS_PER_ROW, card.actions().size()))
                    .stream().map(TelegramCardRenderer::button).toList());
        }
        return new TelegramBotClient.InlineKeyboardMarkup(rows);
    }

    static String escape(String text) {
        return backslashEscape(text, SPECIAL);
    }

    static String escapeCode(String text) {
        return backslashEscape(text, CODE_SPECIAL);
    }

    private static TelegramBotClient.InlineKeyboardButton button(CardAction action) {
        return new TelegramBotClient.InlineKeyboardButton(action.label(), action.payload());
    }

    private static String backslashEscape(String text, String special) {
        StringBuilder escaped = new StringBuilder(text.length() * 2);
        for (char character : text.toCharArray()) {
            if (special.indexOf(character) >= 0) {
                escaped.append('\\');
            }
            escaped.append(character);
        }
        return escaped.toString();
    }
}
