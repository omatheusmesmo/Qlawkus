package dev.omatheusmesmo.qlawkus.messaging.format;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarkdownTablesTest {

    @Test
    void aPipeTableBecomesABulletListForDiscordAndTelegram() {
        String table = """
                | PR | Title |
                | --- | --- |
                | **#658** | Run commands as a separate user |
                | **#700** | Owner answers workers |
                """;

        String flattened = MarkdownTables.flatten(table);

        assertTrue(flattened.contains("**#658**"));
        assertTrue(flattened.contains("Run commands as a separate user"));
        assertFalse(flattened.contains("| ---"));
    }

    @Test
    void aNarrowTableMayStayInAMonospaceBlock() {
        String table = """
                | k | v |
                | --- | --- |
                | a | 1 |
                | b | 2 |
                """;

        String flattened = MarkdownTables.flatten(table);

        assertTrue(flattened.startsWith("```"));
        assertTrue(flattened.contains("k  v"));
    }

    @Test
    void anEmptyTableCellKeepsItsColumn() {
        String table = """
                | PR | Title | Link |
                | --- | --- | --- |
                | **#1** | first | https://a |
                | **#2** |  | https://b |
                """;

        String flattened = MarkdownTables.flatten(table);

        assertTrue(flattened.contains("**#2**"));
        assertTrue(flattened.contains("https://b"), flattened);
    }

    @Test
    void proseWithoutATableIsUnchanged() {
        String text = "Here are three things:\n- one\n- two";

        assertEquals(text, MarkdownTables.flatten(text));
    }

    private static void assertEquals(String expected, String actual) {
        org.junit.jupiter.api.Assertions.assertEquals(expected, actual);
    }

    @Test
    void aVeryWideTableIsReadWithoutRunningOutOfStack() {
        String table = "|" + " h |".repeat(20_000) + "\n|" + " --- |".repeat(20_000) + "\n|" + " c |".repeat(20_000);

        assertFalse(MarkdownTables.flatten(table).contains("---"));
    }
}
