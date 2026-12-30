package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.skill.MarkdownSkillFiles;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.pg.HybridSkillStore;
import dev.omatheusmesmo.qlawkus.store.pg.SkillEntity;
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

    @Test
    void aSkillOnlyTheFilesKnowIsArchivedToo() {
        QuarkusTransaction.requiringNew().run(() -> store.save(new Skill(NAME, "An example", "1. One"), SkillCreator.AGENT));
        QuarkusTransaction.requiringNew().run(() -> SkillEntity.deleteById(NAME));

        assertTrue(QuarkusTransaction.requiringNew().call(() -> store.setArchived(NAME, true)));

        assertEquals(List.of(SkillState.ARCHIVED, SkillCreator.AGENT),
                List.of(info().orElseThrow().state(), info().orElseThrow().creator()));
        assertEquals(SkillState.ACTIVE, inFiles());
    }

    private SkillState inFiles() {
        return new MarkdownSkillFiles(config.roots().stream().map(Path::of).toList()).usageOf(NAME).state();
    }
}
