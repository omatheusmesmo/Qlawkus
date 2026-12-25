package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.skill.SkillSummary;

class SkillIndexRendererTest {

    @Test
    void emptyList_rendersNothing() {
        assertEquals("", SkillIndexRenderer.render(List.of(), 50, 4000));
    }

    @Test
    void rendersNameAndDescriptionBullets() {
        String block = SkillIndexRenderer.render(
                List.of(new SkillSummary("triage-inbox", "Triage the owner's inbox")), 50, 4000);
        assertTrue(block.contains("## Skills"));
        assertTrue(block.contains("- **triage-inbox**: Triage the owner's inbox"));
        assertTrue(block.contains("viewSkill"));
    }

    @Test
    void capsAtMaxAndNotesRemainder() {
        List<SkillSummary> skills = List.of(
                new SkillSummary("a", "first"),
                new SkillSummary("b", "second"),
                new SkillSummary("c", "third"));
        String block = SkillIndexRenderer.render(skills, 2, 4000);
        assertTrue(block.contains("**a**"));
        assertTrue(block.contains("**b**"));
        assertTrue(!block.contains("**c**"));
        assertTrue(block.contains("1 more"));
    }

    @Test
    void aboveTheCeilingTheLeastRecentlyUsedAreListedByNameOnlyAndInTheSameOrder() {
        List<SkillSummary> skills = List.of(
                used("alpha", 1), used("bravo", 5), used("charlie", 3), new SkillSummary("delta", "d".repeat(100)));
        int twoDescriptions = 2 * 100 + 4 * 20;

        String block = SkillIndexRenderer.render(skills, 50, twoDescriptions);

        assertTrue(block.endsWith("- **alpha**\n- **bravo**: " + "d".repeat(100) + "\n- **charlie**: " + "d".repeat(100)
                + "\n- **delta**\n"), block);
    }

    @Test
    void aPinnedSkillKeepsItsDescriptionLongest() {
        SkillSummary pinned = new SkillSummary("alpha", "d".repeat(100), Instant.EPOCH, true);

        String block = SkillIndexRenderer.render(List.of(pinned, used("bravo", 5)), 50, 150);

        assertTrue(block.endsWith("- **alpha**: " + "d".repeat(100) + "\n- **bravo**\n"), block);
    }

    @Test
    void theLeastRecentlyUsedAreTheOnesNotShown() {
        String block = SkillIndexRenderer.render(List.of(used("alpha", 1), used("bravo", 5)), 1, 4000);

        assertTrue(block.contains("**bravo**"), block);
        assertFalse(block.contains("alpha"), block);
        assertTrue(block.contains("call `viewSkill` with `*`"), block);
    }

    private static SkillSummary used(String name, long epochSecond) {
        return new SkillSummary(name, "d".repeat(100), Instant.ofEpochSecond(epochSecond), false);
    }
}
