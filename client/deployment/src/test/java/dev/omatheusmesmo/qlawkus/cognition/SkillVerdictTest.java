package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.skill.Skill;

class SkillVerdictTest {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", "  ", "NONE", "none.", "NONE\nThe turn was a single question." })
    void nothingToKeep(String response) {
        assertInstanceOf(SkillVerdict.Nothing.class, SkillVerdict.of(response));
    }

    @ParameterizedTest
    @ValueSource(strings = { "UPDATE: deploy-site", "update: `Deploy Site`", "UPDATE: <deploy-site>\nIt lacks a step." })
    void anExistingSkillIsNamed(String response) {
        assertEquals(new SkillVerdict.Improve("deploy-site"), SkillVerdict.of(response));
    }

    @Test
    void aNewSkillHasANameADescriptionAndItsSteps() {
        SkillVerdict verdict = SkillVerdict.of("""
                NEW: Deploy Site
                WHY: Every release ends with it, and no skill publishes a site.
                DESCRIPTION: Deploy the static site
                ---
                1. Build it
                ---
                2. Push it""");

        assertEquals(
                new SkillVerdict.Create(new Skill("deploy-site", "Deploy the static site", "1. Build it\n---\n2. Push it")),
                verdict);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "Sure, here is some chatter.",
            "UPDATE:",
            "NEW:\nWHY: often\nDESCRIPTION: x\n---\n1. Do it",
            "NEW: deploy\nDESCRIPTION: no reason to keep it\n---\n1. Do it",
            "NEW: deploy\nWHY: often\n---\n1. No description",
            "NEW: deploy\nWHY: often\nDESCRIPTION: no steps\n---\n",
            "NEW: deploy\nWHY: often\nDESCRIPTION: no steps" })
    void anAnswerInAnotherShapeKeepsNothing(String response) {
        assertInstanceOf(SkillVerdict.Unreadable.class, SkillVerdict.of(response));
    }
}
