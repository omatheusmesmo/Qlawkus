package dev.omatheusmesmo.qlawkus.cognition;

import static org.mockito.Mockito.mock;

import dev.omatheusmesmo.qlawkus.skill.SkillContentGuard;
import dev.omatheusmesmo.qlawkus.skill.SkillSimilarity;
import dev.omatheusmesmo.qlawkus.tool.shell.ChildEnvironment;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

final class SkillGuards {

    private SkillGuards() {
    }

    /** The guard of an agent with no secret of its own. */
    static SkillContentGuard withoutSecrets() {
        return new SkillContentGuard(new SecretRedactor(mock(ChildEnvironment.class)));
    }

    /** Finds no skill like another. */
    static SkillSimilarity withoutSimilarity() {
        return mock(SkillSimilarity.class);
    }
}
