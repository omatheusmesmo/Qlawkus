package dev.omatheusmesmo.qlawkus.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.export.MarkdownFacts.Found;

/** One statement of a memory file becomes one fact, with nothing left out in silence. */
class MarkdownFactsTest {

    @Test
    void eachItemAndEachParagraphIsOneFactThatKeepsItsHeading() {
        assertFacts("""
                # Memory of the agent

                Lives in
                a small town.

                ## Food

                - Likes **black** coffee &amp; tea
                * Eats early
                  most days

                ### Work ##
                1. Uses `git`
                """,
                fact(3, "Lives in a small town."),
                fact(8, "Food: Likes **black** coffee &amp; tea"),
                fact(9, "Food: Eats early most days"),
                fact(13, "Work: Uses `git`"));
    }

    @Test
    void whatBelongsToAnItemStaysWithIt() {
        assertFacts("""
                - Projects:
                  - a garden
                  - a boat
                    - it is blue
                - Pets
                  - a cat

                  that sleeps
                """,
                fact(1, "Projects: a garden; a boat: it is blue"),
                fact(5, "Pets: a cat that sleeps"));
    }

    @Test
    void entriesBetweenSectionSignsAreTakenWhole() {
        assertFacts("Likes tea\n§\nTwo lines\n- of one entry\n §\n\n§\n\n# Not a heading",
                fact(1, "Likes tea"), fact(3, "Two lines\n- of one entry"), fact(9, "# Not a heading"));
        assertFacts("---\ntitle: x\n---\nLikes tea\n§\nLikes rain", fact(4, "Likes tea"), fact(6, "Likes rain"));
        assertFacts("Costs 5 § of the law", fact(1, "Costs 5 § of the law"));
    }

    @Test
    void whatIsNoStatementIsNamedAndNotTaken() {
        List<Found> found = MarkdownFacts.read("""
                ---
                name: memory
                ---
                ```
                rm -rf build
                ```

                - run this
                  ```
                  make
                  ```

                > somebody said

                ***

                Likes tea
                """);

        assertEquals(List.of(4, 8, 13, 17), found.stream().map(Found::line).toList());
        assertEquals(List.of("", "", "", "Likes tea"), found.stream().map(Found::text).toList());
    }

    @Test
    void aFileWithNothingInItHasNoFact() {
        assertTrue(MarkdownFacts.read("").isEmpty());
        assertTrue(MarkdownFacts.read("# Memory\n\n## Food\n\n<!-- nothing yet -->\n").isEmpty());
        assertTrue(MarkdownFacts.read("-\n- \n").isEmpty());
    }

    private static Found fact(int line, String text) {
        return new Found(line, text);
    }

    private static void assertFacts(String markdown, Found... facts) {
        assertEquals(List.of(facts), MarkdownFacts.read(markdown));
    }
}
