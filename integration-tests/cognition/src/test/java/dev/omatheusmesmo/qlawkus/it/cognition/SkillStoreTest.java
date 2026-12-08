package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.pg.PgSkillStore;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Boots the full extension against a real Postgres (Dev Services) to verify the skill subsystem
 * wiring that unit tests cannot: backend selection, the pgvector store + V6 migration, and the
 * build-time bundled-skill pipeline surfacing in the live index. No LLM is needed.
 */
@QuarkusTest
class SkillStoreTest {

    @Inject
    SkillStore skillStore;

    @Test
    void configuredBackend_isPgvector() {
        assertInstanceOf(PgSkillStore.class, ClientProxy.unwrap(skillStore),
                "the module sets qlawkus.cognition.backend=pgvector, so the skill store must be PgSkillStore");
    }

    @Test
    void crud_roundTripAgainstDatabase() {
        skillStore.save(new Skill("it-skill", "an integration test skill", "1. do the thing"));

        assertTrue(skillStore.get("it-skill").isPresent());
        assertEquals("an integration test skill", skillStore.get("it-skill").get().description());
        assertTrue(skillStore.index().stream().anyMatch(s -> s.name().equals("it-skill")));

        assertTrue(skillStore.delete("it-skill"));
        assertTrue(skillStore.get("it-skill").isEmpty());
    }

    @Test
    void bundledSkill_discoveredAtBuildTime_isInLiveIndex() {
        assertTrue(skillStore.index().stream().anyMatch(s -> s.name().equals("it-bundled")),
                "bundled skill should be merged into the live index");
        assertTrue(skillStore.get("it-bundled").isPresent());
        assertTrue(skillStore.get("it-bundled").get().body().contains("IT Bundled Skill"));
    }
}
