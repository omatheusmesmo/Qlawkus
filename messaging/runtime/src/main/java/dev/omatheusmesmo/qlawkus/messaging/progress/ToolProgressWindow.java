package dev.omatheusmesmo.qlawkus.messaging.progress;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The lines of a status message: the most recent tool calls, with a count of the older ones that
 * scrolled off. Tool results never enter it.
 */
public final class ToolProgressWindow {

    static final int TRACE_LIMIT = 200;

    private final int maxLines;
    private final List<Line> lines = new ArrayList<>();
    private final List<Line> history = new ArrayList<>();
    private int total;

    public ToolProgressWindow(int maxLines) {
        if (maxLines < 1) {
            throw new IllegalArgumentException("maxLines must be at least 1");
        }
        this.maxLines = maxLines;
    }

    public void started(String id, String name, String detail) {
        Line line = new Line(id, name, detail, null, true);
        lines.add(line);
        history.add(line);
        total++;
        while (lines.size() > maxLines) {
            lines.remove(0);
        }
        while (history.size() > TRACE_LIMIT) {
            history.remove(0);
        }
    }

    /** Completes the line of a call that started earlier; a call that already scrolled off stays off. */
    public void ended(String id, String name, boolean ok, long durationMs) {
        complete(lines, id, ok, durationMs);
        complete(history, id, ok, durationMs);
    }

    private static void complete(List<Line> target, String id, boolean ok, long durationMs) {
        for (int i = target.size() - 1; i >= 0; i--) {
            Line line = target.get(i);
            if (line.id().equals(id)) {
                target.set(i, new Line(id, line.name(), line.detail(), durationMs, ok));
                return;
            }
        }
    }

    /** Every call of the turn that the bounded history still holds, including those the window scrolled off. */
    public ToolTrace trace() {
        return new ToolTrace(history.stream().map(Line::render).toList(), total - history.size());
    }

    public int total() {
        return total;
    }

    public String render() {
        StringBuilder text = new StringBuilder();
        int earlier = total - lines.size();
        if (earlier > 0) {
            text.append('+').append(earlier).append(" earlier").append('\n');
        }
        for (Line line : lines) {
            text.append(line.render()).append('\n');
        }
        return text.toString().stripTrailing();
    }

    static String seconds(long durationMs) {
        return String.format(Locale.ROOT, "%.1fs", durationMs / 1000.0);
    }

    private record Line(String id, String name, String detail, Long durationMs, boolean ok) {

        String render() {
            StringBuilder line = new StringBuilder(ToolEmoji.of(name)).append(' ').append(name);
            if (detail != null) {
                line.append(": ").append(detail);
            }
            if (durationMs != null) {
                line.append(" (").append(seconds(durationMs)).append(')');
            }
            if (!ok) {
                line.append(" failed");
            }
            return line.toString();
        }
    }
}
