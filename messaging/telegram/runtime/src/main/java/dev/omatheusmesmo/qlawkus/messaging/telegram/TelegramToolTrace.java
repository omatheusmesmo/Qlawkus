package dev.omatheusmesmo.qlawkus.messaging.telegram;

import java.util.List;

import dev.omatheusmesmo.qlawkus.messaging.progress.ToolTrace;

/**
 * Draws the closing status message of a turn as MarkdownV2: the summary line, then the whole tool trace in one
 * expandable blockquote, so the trace is one tap away instead of deleted or cluttering the chat. Every text
 * value is escaped, so a tool argument cannot close the quote or open markup. When the trace does not fit the
 * message limit the oldest lines go first and the opening line counts them.
 */
final class TelegramToolTrace {

    static final int MAX_LENGTH = 4096;

    private TelegramToolTrace() {
    }

    static String render(String summary, ToolTrace trace) {
        List<String> lines = trace.lines();
        String text = compose(summary, lines, trace.earlier());
        for (int dropped = 1; text.length() > MAX_LENGTH && dropped <= lines.size(); dropped++) {
            text = compose(summary, lines.subList(dropped, lines.size()), trace.earlier() + dropped);
        }
        return text;
    }

    private static String compose(String summary, List<String> lines, int earlier) {
        String escapedSummary = TelegramCardRenderer.escape(summary);
        if (lines.isEmpty() && earlier == 0) {
            return escapedSummary;
        }
        StringBuilder text = new StringBuilder(escapedSummary).append('\n').append("**>");
        boolean first = true;
        if (earlier > 0) {
            text.append(TelegramCardRenderer.escape("+" + earlier + " earlier"));
            first = false;
        }
        for (String line : lines) {
            if (!first) {
                text.append("\n>");
            }
            text.append(TelegramCardRenderer.escape(singleLine(line)));
            first = false;
        }
        return text.append("||").toString();
    }

    private static String singleLine(String line) {
        return line.replace('\n', ' ').replace('\r', ' ');
    }
}
