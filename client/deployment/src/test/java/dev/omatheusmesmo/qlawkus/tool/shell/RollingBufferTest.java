package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

class RollingBufferTest {

    @Test
    void addLine_andReadFromStart() {
        RollingBuffer buffer = new RollingBuffer(100);
        buffer.addLine("line1");
        buffer.addLine("line2");
        buffer.addLine("line3");

        List<String> lines = buffer.getLinesFrom(0);
        assertEquals(List.of("line1", "line2", "line3"), lines);
    }

    @Test
    void getLinesFrom_withOffset() {
        RollingBuffer buffer = new RollingBuffer(100);
        buffer.addLine("line0");
        buffer.addLine("line1");
        buffer.addLine("line2");

        List<String> lines = buffer.getLinesFrom(1);
        assertEquals(List.of("line1", "line2"), lines);
    }

    @Test
    void rollsOver_whenMaxLinesExceeded() {
        RollingBuffer buffer = new RollingBuffer(3);
        buffer.addLine("a");
        buffer.addLine("b");
        buffer.addLine("c");
        buffer.addLine("d");
        buffer.addLine("e");

        assertEquals(3, buffer.size());
        assertEquals(5, buffer.getTotalLinesAdded());

        List<String> lines = buffer.getLinesFrom(0);
        assertEquals(List.of("c", "d", "e"), lines);
    }

    @Test
    void getLinesFrom_offsetBeyondBuffer() {
        RollingBuffer buffer = new RollingBuffer(100);
        buffer.addLine("only");

        List<String> lines = buffer.getLinesFrom(10);
        assertTrue(lines.isEmpty(), "Offset beyond buffer should return empty");
    }

    @Test
    void getLinesFrom_offsetAccountForDiscarded() {
        RollingBuffer buffer = new RollingBuffer(2);
        buffer.addLine("a");
        buffer.addLine("b");
        buffer.addLine("c");

        List<String> lines = buffer.getLinesFrom(1);
        assertEquals(List.of("b", "c"), lines, "Offset 1 should skip 'a', but 'a' was discarded so start from 'b'");
    }

    @Test
    void hasMoreAfter() {
        RollingBuffer buffer = new RollingBuffer(100);
        buffer.addLine("a");
        buffer.addLine("b");

        assertTrue(buffer.hasMoreAfter(0));
        assertTrue(buffer.hasMoreAfter(1));
        assertFalse(buffer.hasMoreAfter(2));
    }

    @Test
    void clear_resetsState() {
        RollingBuffer buffer = new RollingBuffer(100);
        buffer.addLine("a");
        buffer.addLine("b");
        buffer.clear();

        assertEquals(0, buffer.size());
        assertEquals(0, buffer.getTotalLinesAdded());
        assertTrue(buffer.getLinesFrom(0).isEmpty());
    }

    @Test
    void getLinesFrom_offsetAtExactEnd_returnsEmpty() {
        RollingBuffer buffer = new RollingBuffer(100);
        buffer.addLine("a");
        buffer.addLine("b");

        List<String> lines = buffer.getLinesFrom(2);
        assertTrue(lines.isEmpty(), "Offset at exact end should return empty");
    }

    @Test
    void getTotalLinesAdded_tracksDiscardedLines() {
        RollingBuffer buffer = new RollingBuffer(2);
        buffer.addLine("a");
        buffer.addLine("b");
        buffer.addLine("c");

        assertEquals(3, buffer.getTotalLinesAdded(), "Should count all lines including discarded");
        assertEquals(2, buffer.size(), "Current size should respect maxLines");
    }

    @Test
    void hasMoreAfter_withRollover() {
        RollingBuffer buffer = new RollingBuffer(2);
        buffer.addLine("a");
        buffer.addLine("b");
        buffer.addLine("c");

        assertTrue(buffer.hasMoreAfter(0), "Should have more after offset 0");
        assertTrue(buffer.hasMoreAfter(1), "Should have more after offset 1");
        assertTrue(buffer.hasMoreAfter(2), "Should have more after offset 2 (3 lines added total)");
        assertFalse(buffer.hasMoreAfter(3), "Should not have more after offset 3");
    }

    @Test
    void singleLineBuffer() {
        RollingBuffer buffer = new RollingBuffer(1);
        buffer.addLine("first");
        buffer.addLine("second");

        assertEquals(1, buffer.size());
        assertEquals(List.of("second"), buffer.getLinesFrom(0));
        assertEquals(2, buffer.getTotalLinesAdded());
    }

    @Test
    void snapshotFrom_reportsDroppedLinesAndNextOffset() {
        RollingBuffer buffer = new RollingBuffer(3);
        buffer.addLine("a");
        buffer.addLine("b");
        buffer.addLine("c");
        buffer.addLine("d");
        buffer.addLine("e");

        RollingBuffer.Snapshot fromStart = buffer.snapshotFrom(0);
        assertEquals(List.of("c", "d", "e"), fromStart.lines());
        assertEquals(2, fromStart.droppedLines());
        assertEquals(5, fromStart.nextOffset());

        RollingBuffer.Snapshot fromRetained = buffer.snapshotFrom(3);
        assertEquals(List.of("d", "e"), fromRetained.lines());
        assertEquals(0, fromRetained.droppedLines());
        assertEquals(5, fromRetained.nextOffset());

        RollingBuffer.Snapshot atEnd = buffer.snapshotFrom(5);
        assertTrue(atEnd.lines().isEmpty());
        assertEquals(0, atEnd.droppedLines());
        assertEquals(5, atEnd.nextOffset());

        RollingBuffer.Snapshot negative = buffer.snapshotFrom(-1);
        assertTrue(negative.lines().isEmpty());
        assertEquals(0, negative.droppedLines());
        assertEquals(0, negative.nextOffset());
    }
}
