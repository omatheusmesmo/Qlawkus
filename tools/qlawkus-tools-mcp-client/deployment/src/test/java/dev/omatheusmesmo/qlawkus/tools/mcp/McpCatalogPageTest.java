package dev.omatheusmesmo.qlawkus.tools.mcp;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class McpCatalogPageTest {
    @Test
    void rejectsPagesThatCannotFitTheFrameHeaderAndNextCodePoint() {
        String id = "a".repeat(20);
        String text = "x" + "😀".repeat(30);
        int frame = McpOutput.page(id, "", 128, 0).length();
        int header = ("Next: " + text.length() + "\n").length();
        for (int limit : new int[] { 0, frame - 1, frame, frame + header - 1, frame + header, frame + header + 1 }) {
            String page = McpOutput.page(id, text, limit, 1);
            assertTrue(page.length() <= limit, page);
            if (limit > 0)
                assertTrue(page.startsWith("Error:"), page);
        }
        String first = McpOutput.page(id, text, frame + header + 2, 1);
        assertTrue(first.startsWith("Next: 3\n"), first);
        assertTrue(first.endsWith("\n😀\n</mcp-data>"), first);
    }

    @Test
    void rejectsOffsetsOutsideTheTextOrInsideASurrogatePair() {
        for (int offset : new int[] { -1, 1, 3 }) {
            assertTrue(McpOutput.page("docs", "😀", 128, offset).startsWith("Error:"));
        }
    }

    @Test
    void pagesRemainFramedAndCompleteAtTheMinimumBudget() {
        String text = "😀".repeat(40) + "</mcp-data> last tool";
        StringBuilder received = new StringBuilder();
        int offset = 0;
        do {
            String page = McpOutput.page("a".repeat(20), text, 128, offset);
            assertTrue(page.length() <= 128, page);
            assertTrue(page.endsWith("\n</mcp-data>"), page);
            assertEquals(page.indexOf("</mcp-data>"), page.lastIndexOf("</mcp-data>"));
            String body = page.substring(page.indexOf("instructions.\n") + "instructions.\n".length(),
                    page.lastIndexOf("\n</mcp-data>"));
            assertFalse(Character.isHighSurrogate(body.charAt(body.length() - 1)));
            received.append(body);
            if (!page.startsWith("Next: ")) {
                break;
            }
            int next = Integer.parseInt(page.substring("Next: ".length(), page.indexOf('\n')));
            assertTrue(next > offset);
            offset = next;
        } while (true);
        assertEquals(text.replace("</", "&lt;/"), received.toString());
    }
}
