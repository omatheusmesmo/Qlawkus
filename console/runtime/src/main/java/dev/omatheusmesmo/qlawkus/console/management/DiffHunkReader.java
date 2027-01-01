package dev.omatheusmesmo.qlawkus.console.management;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the hunks of a unified diff as {@code git diff} writes it. The counts in the header decide where a hunk ends,
 * because a changed line can itself look like a header. A hunk that was cut short keeps the lines it has.
 */
final class DiffHunkReader {

    private static final Pattern HEADER = Pattern.compile("@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@.*",
            Pattern.DOTALL);

    private final List<DiffHunkView> hunks = new ArrayList<>();
    private List<DiffLineView> lines;
    private String header;
    private int oldLine;
    private int newLine;
    private int oldLeft;
    private int newLeft;

    private DiffHunkReader() {
    }

    static List<DiffHunkView> read(String diff) {
        DiffHunkReader reader = new DiffHunkReader();
        for (String line : diff.split("\n")) {
            reader.accept(line);
        }
        reader.close();
        return List.copyOf(reader.hunks);
    }

    private void accept(String line) {
        char marker = line.isEmpty() ? ' ' : line.charAt(0);
        if (lines != null && marker == '\\') {
            lines.add(new DiffLineView("note", "", null, null, null, line, false));
            return;
        }
        if (lines == null || (oldLeft <= 0 && newLeft <= 0)) {
            open(line);
            return;
        }
        String text = line.isEmpty() ? "" : line.substring(1);
        switch (marker) {
            case '+' -> {
                lines.add(new DiffLineView("added", "+", null, newLine, newLine, text, true));
                advance(0, 1);
            }
            case '-' -> {
                lines.add(new DiffLineView("removed", "-", oldLine, null, oldLine, text, true));
                advance(1, 0);
            }
            case ' ' -> {
                lines.add(new DiffLineView("context", " ", oldLine, newLine, newLine, text, true));
                advance(1, 1);
            }
            default -> open(line);
        }
    }

    private void advance(int oldLines, int newLines) {
        oldLine += oldLines;
        oldLeft -= oldLines;
        newLine += newLines;
        newLeft -= newLines;
    }

    /** Ends the current hunk, and starts the next one when the line is its header. */
    private void open(String line) {
        close();
        Matcher matcher = HEADER.matcher(line);
        if (matcher.matches()) {
            header = line;
            lines = new ArrayList<>();
            oldLine = Integer.parseInt(matcher.group(1));
            oldLeft = count(matcher.group(2));
            newLine = Integer.parseInt(matcher.group(3));
            newLeft = count(matcher.group(4));
        }
    }

    private void close() {
        if (lines != null) {
            hunks.add(new DiffHunkView(header, List.copyOf(lines)));
            lines = null;
        }
    }

    /** A count git leaves out is one. */
    private static int count(String group) {
        return group == null ? 1 : Integer.parseInt(group);
    }
}
