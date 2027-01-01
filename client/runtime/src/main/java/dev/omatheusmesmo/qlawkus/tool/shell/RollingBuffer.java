package dev.omatheusmesmo.qlawkus.tool.shell;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

public class RollingBuffer {

    /**
     * Consistent read of lines from a logical offset, including how many lines before that offset
     * were already discarded by the buffer limit.
     */
    public record Snapshot(List<String> lines, int nextOffset, int droppedLines) {
    }

    private final Deque<String> lines = new ArrayDeque<>();
    private final int maxLines;
    private int totalLinesAdded;

    public RollingBuffer(int maxLines) {
        this.maxLines = maxLines;
    }

    public synchronized void addLine(String line) {
        lines.addLast(line);
        totalLinesAdded++;
        while (lines.size() > maxLines) {
            lines.removeFirst();
        }
    }

    public List<String> getLinesFrom(int offset) {
        return snapshotFrom(offset).lines();
    }

    public synchronized Snapshot snapshotFrom(int offset) {
        if (offset < 0) {
            return new Snapshot(List.of(), 0, 0);
        }
        if (offset >= totalLinesAdded) {
            return new Snapshot(List.of(), offset, 0);
        }
        int discarded = totalLinesAdded - lines.size();
        int dropped = Math.max(0, discarded - offset);
        int startIndex = Math.max(0, offset - discarded);
        List<String> result = new ArrayList<>();
        int idx = 0;
        for (String line : lines) {
            if (idx >= startIndex) {
                result.add(line);
            }
            idx++;
        }
        int nextOffset = discarded + startIndex + result.size();
        return new Snapshot(result, nextOffset, dropped);
    }

    public synchronized boolean hasMoreAfter(int offset) {
        return offset < totalLinesAdded;
    }

    public synchronized int getTotalLinesAdded() {
        return totalLinesAdded;
    }

    public synchronized int size() {
        return lines.size();
    }

    public synchronized void clear() {
        lines.clear();
        totalLinesAdded = 0;
    }
}
