package dev.omatheusmesmo.qlawkus.messaging.telegram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.messaging.progress.ToolTrace;

class TelegramToolTraceTest {

    private static final Pattern EARLIER = Pattern.compile("\\*\\*>\\\\\\+(\\d+) earlier\n");

    @Test
    void theSummaryIsFollowedByTheWholeTraceInOneExpandableBlockquote() {
        ToolTrace trace = new ToolTrace(List.of("📊 queryMetrics (0.4s)", "🔎 webSearch (1.0s)"), 0);

        assertEquals("2 tools, 4\\.2s\n**>📊 queryMetrics \\(0\\.4s\\)\n>🔎 webSearch \\(1\\.0s\\)||",
                TelegramToolTrace.render("2 tools, 4.2s", trace));
    }

    @Test
    void aTraceLineCannotCloseTheBlockquoteOrOpenMarkup() {
        ToolTrace trace = new ToolTrace(List.of("💻 shellExec: echo a||b *x* _y_ [z](http://e.test) ~w~"), 0);

        String text = TelegramToolTrace.render("1 tool, 1.0s", trace);

        assertTrue(text.endsWith("||"));
        assertEquals(text.length() - 2, text.indexOf("||"), "the only unescaped || is the closing one");
        assertTrue(text.contains("a\\|\\|b"));
        assertTrue(text.contains("\\*x\\* \\_y\\_ \\[z\\]\\(http://e\\.test\\) \\~w\\~"));
    }

    @Test
    void aLineBreakInsideADetailDoesNotSplitTheBlockquote() {
        ToolTrace trace = new ToolTrace(List.of("💻 shellExec: first\nsecond\r\nthird"), 0);

        String text = TelegramToolTrace.render("1 tool, 1.0s", trace);

        assertEquals("1 tool, 1\\.0s\n**>💻 shellExec: first second  third||", text);
    }

    @Test
    void aLongTraceKeepsTheNewestLinesWithinTheMessageLimitAndCountsTheRest() {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            lines.add("🔎 webSearch: query number " + i + " with some more words to fill the line");
        }

        String text = TelegramToolTrace.render("200 tools, 90.0s", new ToolTrace(lines, 7));

        assertTrue(text.length() <= TelegramToolTrace.MAX_LENGTH, "length " + text.length());
        assertTrue(text.contains("query number 199 "), "the newest call stays");
        assertFalse(text.contains("query number 0 "), "the oldest call is dropped");
        Matcher earlier = EARLIER.matcher(text);
        assertTrue(earlier.find(), "the blockquote opens with the count of earlier calls");
        int kept = text.split("query number", -1).length - 1;
        assertEquals(200 + 7, Integer.parseInt(earlier.group(1)) + kept);
    }

    @Test
    void aTurnWithNoTraceIsJustTheEscapedSummary() {
        assertEquals("0 tools, 0\\.1s", TelegramToolTrace.render("0 tools, 0.1s", new ToolTrace(List.of(), 0)));
    }
}
