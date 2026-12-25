package dev.omatheusmesmo.qlawkus.messaging.format;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Turns GitHub-style pipe tables into a bullet list or a narrow monospace block when the platform cannot
 * render tables (Discord, Telegram). Non-table text is unchanged.
 */
public final class MarkdownTables {

    private static final Pattern SEPARATOR_ROW = Pattern
            .compile("\\|?+\\s*+:?+-{2,}+:?+\\s*+(?:\\|\\s*+:?+-{2,}+:?+\\s*+)++\\|?+\\s*+");

    private MarkdownTables() {
    }

    public static String flatten(String text) {
        if (text == null || text.isBlank()) {
            return text == null ? "" : text;
        }
        List<String> lines = text.lines().toList();
        List<String> out = new ArrayList<>();
        int index = 0;
        while (index < lines.size()) {
            int start = findTableStart(lines, index);
            if (start < 0) {
                out.add(lines.get(index));
                index++;
                continue;
            }
            int end = tableEnd(lines, start);
            out.add(renderTable(lines.subList(start, end)));
            index = end;
        }
        return String.join("\n", out);
    }

    private static int findTableStart(List<String> lines, int from) {
        for (int index = from; index < lines.size() - 1; index++) {
            if (isPipeRow(lines.get(index)) && SEPARATOR_ROW.matcher(lines.get(index + 1).strip()).matches()) {
                return index;
            }
        }
        return -1;
    }

    private static int tableEnd(List<String> lines, int start) {
        int index = start;
        while (index < lines.size() && isPipeRow(lines.get(index))) {
            index++;
        }
        return index;
    }

    private static boolean isPipeRow(String line) {
        String trimmed = line.strip();
        return trimmed.contains("|") && trimmed.chars().filter(character -> character == '|').count() >= 2;
    }

    private static String renderTable(List<String> tableRows) {
        if (tableRows.size() < 2) {
            return String.join("\n", tableRows);
        }
        List<String> headers = cells(tableRows.get(0));
        List<List<String>> body = new ArrayList<>();
        for (int row = 2; row < tableRows.size(); row++) {
            body.add(cells(tableRows.get(row)));
        }
        if (headers.isEmpty() || body.isEmpty()) {
            return String.join("\n", tableRows);
        }
        int columns = headers.size();
        if (columns <= 2 && fitsCodeBlock(headers, body)) {
            return renderCodeBlock(headers, body);
        }
        return renderList(headers, body);
    }

    private static boolean fitsCodeBlock(List<String> headers, List<List<String>> body) {
        int width = headers.stream().mapToInt(String::length).sum() + headers.size() * 3;
        if (width > 48) {
            return false;
        }
        for (List<String> row : body) {
            int rowWidth = row.stream().mapToInt(String::length).sum() + row.size() * 3;
            if (rowWidth > 52) {
                return false;
            }
        }
        return body.size() <= 12;
    }

    private static String renderCodeBlock(List<String> headers, List<List<String>> body) {
        StringBuilder block = new StringBuilder("```\n");
        block.append(String.join("  ", headers)).append('\n');
        for (List<String> row : body) {
            List<String> padded = new ArrayList<>();
            for (int index = 0; index < headers.size(); index++) {
                padded.add(index < row.size() ? row.get(index) : "");
            }
            block.append(String.join("  ", padded)).append('\n');
        }
        block.append("```");
        return block.toString();
    }

    private static String renderList(List<String> headers, List<List<String>> body) {
        List<String> bullets = new ArrayList<>();
        for (List<String> row : body) {
            if (row.isEmpty()) {
                continue;
            }
            String label = row.get(0).strip();
            if (label.isEmpty()) {
                continue;
            }
            if (row.size() == 1) {
                bullets.add("- **" + escapeBold(label) + "**");
                continue;
            }
            StringBuilder detail = new StringBuilder();
            for (int index = 1; index < row.size() && index < headers.size(); index++) {
                String value = row.get(index).strip();
                if (value.isEmpty()) {
                    continue;
                }
                if (!detail.isEmpty()) {
                    detail.append(": ");
                }
                String header = headers.get(index).strip();
                if (!header.isEmpty()) {
                    detail.append(header).append(' ').append(value);
                } else {
                    detail.append(value);
                }
            }
            if (detail.isEmpty()) {
                for (int index = 1; index < row.size(); index++) {
                    String value = row.get(index).strip();
                    if (!value.isEmpty()) {
                        detail.append(value);
                        break;
                    }
                }
            }
            String bulletLabel;
            if (label.startsWith("**") && label.endsWith("**") && label.length() > 4) {
                bulletLabel = label;
            } else {
                bulletLabel = "**" + escapeBold(label) + "**";
            }
            bullets.add("- " + bulletLabel + (detail.isEmpty() ? "" : " " + detail));
        }
        return String.join("\n", bullets);
    }

    private static String escapeBold(String text) {
        return text.replace("*", "\\*");
    }

    private static List<String> cells(String row) {
        String trimmed = row.strip();
        if (trimmed.startsWith("|")) {
            trimmed = trimmed.substring(1);
        }
        if (trimmed.endsWith("|")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        List<String> parts = new ArrayList<>();
        for (String cell : trimmed.split("\\|", -1)) {
            parts.add(cell.strip());
        }
        return parts;
    }
}
