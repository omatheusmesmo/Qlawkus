package dev.omatheusmesmo.qlawkus.messaging.card;

import java.util.ArrayList;
import java.util.List;

import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardField;
import dev.omatheusmesmo.qlawkus.card.CardLanguage;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;

/**
 * Renders a {@link MessageCard} as the text a platform shows when it cannot draw the card natively. The mark
 * comes from {@link BrandMarks}, every line is escaped for the platform's markup, and the actions with a
 * typed command are named in a closing line, so the owner can always answer in text.
 */
public final class CardTextRenderer {

    private static final String ZERO_WIDTH_SPACE = "​";
    private static final String TELEGRAM_SPECIAL = "\\_*[]()~`>#+-=|{}.!";
    private static final String DISCORD_SPECIAL = "\\*_~|`>#[]()";
    private static final String NEUTRALISED_MARKERS = "*_~`";

    private CardTextRenderer() {
    }

    public static String render(MessageCard card, MessagingFormat format) {
        Dialect dialect = Dialect.of(format);
        List<String> lines = new ArrayList<>();
        lines.add(mark(card.state()) + " " + dialect.bold(dialect.escape(card.title())));
        card.lines().forEach(line -> lines.add(dialect.escape(line.value())));
        card.fields().forEach(field -> lines.add(markPrefix(field)
                + dialect.escape(field.label() + ": " + field.value().value())));
        card.progress()
                .ifPresent(progress -> lines.add(dialect.escape(BrandMarks.progress(progress.done(), progress.total()))));
        List<String> commands = card.actions().stream().map(CardAction::command).filter(command -> !command.isEmpty())
                .toList();
        card.footer().filter(footer -> !footerNamedByCommand(footer, commands))
                .ifPresent(footer -> lines.add(dialect.escape(footer)));
        if (!commands.isEmpty()) {
            lines.add(dialect.escape(replyLine(commands, card.language())));
        }
        return String.join("\n", lines);
    }

    /**
     * The line that names the typed commands. Commands that end in the same argument (the request id of
     * {@code /approve 7f3a} and {@code /deny 7f3a}) name it once: "Reply /approve or /deny followed by 7f3a."
     * A card written in Portuguese has the line in Portuguese; the commands stay the same.
     */
    public static String replyLine(List<String> commands, String language) {
        boolean portuguese = CardLanguage.isPortuguese(language);
        String reply = portuguese ? "Responda " : "Reply ";
        String or = portuguese ? " ou " : " or ";
        String sharedArgument = sharedArgument(commands);
        if (sharedArgument.isEmpty()) {
            return reply + String.join(or, commands) + ".";
        }
        List<String> verbs = commands.stream().map(command -> command.substring(0, command.indexOf(' '))).toList();
        return reply + String.join(or, verbs) + (portuguese ? " seguido de " : " followed by ") + sharedArgument + ".";
    }

    private static String sharedArgument(List<String> commands) {
        if (commands.size() < 2) {
            return "";
        }
        String argument = null;
        for (String command : commands) {
            int space = command.indexOf(' ');
            if (space < 0 || space == command.length() - 1) {
                return "";
            }
            String rest = command.substring(space + 1);
            if (argument != null && !argument.equals(rest)) {
                return "";
            }
            argument = rest;
        }
        return argument;
    }

    /**
     * Whether the footer's last word (the request id in "Request 7f3a") is a whole word of a typed command, so the
     * reply line already shows it and the footer would repeat it.
     */
    public static boolean footerNamedByCommand(String footer, List<String> commands) {
        if (footer.isBlank()) {
            return false;
        }
        String[] words = footer.strip().split("\\s+");
        String lastWord = words[words.length - 1];
        return commands.stream().anyMatch(command -> List.of(command.split("\\s+")).contains(lastWord));
    }

    /**
     * Escapes untrusted text for Slack's mrkdwn: the three characters Slack treats as control characters become
     * entities, so the text cannot mention a channel or open a link, and a marker character is followed by a
     * zero-width space so it cannot format what follows.
     */
    public static String escapeSlack(String text) {
        return Dialect.SLACK.escape(text);
    }

    /** The mark of the state a field carries and a space, or nothing for a field without one. */
    public static String markPrefix(CardField field) {
        return field.mark().map(state -> mark(state) + " ").orElse("");
    }

    public static String mark(CardState state) {
        return BrandMarks.of(state);
    }

    private enum Dialect {
        PLAIN {
            @Override
            String escape(String text) {
                return text;
            }

            @Override
            String bold(String text) {
                return text;
            }
        },
        TELEGRAM {
            @Override
            String escape(String text) {
                return backslashEscape(text, TELEGRAM_SPECIAL);
            }

            @Override
            String bold(String text) {
                return "*" + text + "*";
            }
        },
        DISCORD {
            @Override
            String escape(String text) {
                return backslashEscape(text, DISCORD_SPECIAL);
            }

            @Override
            String bold(String text) {
                return "**" + text + "**";
            }
        },
        SLACK {
            @Override
            String escape(String text) {
                return neutraliseMarkers(text
                        .replace("&", "&amp;")
                        .replace("<", "&lt;")
                        .replace(">", "&gt;"));
            }

            @Override
            String bold(String text) {
                return "*" + text + "*";
            }
        },
        WHATSAPP {
            @Override
            String escape(String text) {
                return neutraliseMarkers(text);
            }

            @Override
            String bold(String text) {
                return "*" + text + "*";
            }
        };

        abstract String escape(String text);

        abstract String bold(String text);

        static Dialect of(MessagingFormat format) {
            return switch (format) {
                case TELEGRAM_MARKDOWN_V2 -> TELEGRAM;
                case DISCORD_MARKDOWN -> DISCORD;
                case SLACK_MARKDOWN -> SLACK;
                case WHATSAPP_HTML -> WHATSAPP;
                case PLAIN_TEXT -> PLAIN;
            };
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

        private static String neutraliseMarkers(String text) {
            StringBuilder neutral = new StringBuilder(text.length() * 2);
            for (char character : text.toCharArray()) {
                neutral.append(character);
                if (NEUTRALISED_MARKERS.indexOf(character) >= 0) {
                    neutral.append(ZERO_WIDTH_SPACE);
                }
            }
            return neutral.toString();
        }
    }
}
