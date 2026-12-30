package dev.omatheusmesmo.qlawkus.it.cognition;

import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.pg.PgSkillStore;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class SkillProposalPgTest extends SkillProposalContract {

    @Inject
    PgSkillStore store;

    @Override
    SkillStore store() {
        return store;
    }
}
