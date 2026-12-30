package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.skill.MarkdownSkillFiles;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.pg.HybridSkillStore;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class SkillProposalHybridTest extends SkillProposalContract {

    @Inject
    HybridSkillStore store;

    @Inject
    SkillsConfig config;

    @Override
    SkillStore store() {
        return store;
    }

    @Test
    void theFilesFollowSoThatGoingBackToThemChangesNothing() {
        QuarkusTransaction.requiringNew().run(() -> store.learn(new Skill(NAME, "An example", "1. One")));
        assertEquals(SkillState.PROPOSED, inFiles());

        QuarkusTransaction.requiringNew().run(() -> store.recordUse(NAME));
        QuarkusTransaction.requiringNew().run(() -> store.recordUse(NAME));
        assertEquals(SkillState.ACTIVE, inFiles());
    }

    private SkillState inFiles() {
        return new MarkdownSkillFiles(config.roots().stream().map(Path::of).toList()).usageOf(NAME).state();
    }
}
