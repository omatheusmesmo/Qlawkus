package dev.omatheusmesmo.qlawkus.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ToolResultCapTest {

    @Test
    void leavesShortTextUntouched() {
        assertEquals("short", ToolResultCap.truncate("short", 20));
        assertEquals("", ToolResultCap.truncate(null, 20));
        assertEquals("", ToolResultCap.truncate("text", 0));
    }

    @Test
    void truncatesWithExactLeftCountWithinBudget() {
        String input = "a".repeat(200);
        String out = ToolResultCap.truncate(input, 100);
        assertTrue(out.length() <= 100, "length=" + out.length());
        int markerStart = out.indexOf("\n[truncated] (cut, ");
        assertTrue(markerStart > 0, out);
        String prefix = out.substring(0, markerStart);
        String expectedLeft = Integer.toString(input.length() - prefix.length());
        assertTrue(out.endsWith("(cut, " + expectedLeft + " characters left)"), out);
    }

    @Test
    void neverSplitsSurrogatePairAtBoundary() {
        String pair = "\uD83D\uDE00";
        String input = "x".repeat(60) + pair + "y".repeat(60);
        String markerSample = "\n[truncated] (cut, 61 characters left)";
        int budget = 61 + markerSample.length();
        String out = ToolResultCap.truncate(input, budget);
        assertTrue(out.length() <= budget, "length=" + out.length());
        int markerStart = out.indexOf("\n[truncated]");
        String kept = out.substring(0, markerStart);
        assertEquals(60, kept.length());
    }
}
