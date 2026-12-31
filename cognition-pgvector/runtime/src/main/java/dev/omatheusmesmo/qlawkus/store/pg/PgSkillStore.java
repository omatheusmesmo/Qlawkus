package dev.omatheusmesmo.qlawkus.store.pg;

import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.skill.BundledSkills;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.SkillSummary;

/**
 * Postgres-backed {@link SkillStore}, active when {@code qlawkus.cognition.backend=pgvector}. Skills live in the {@code skill}
 * table. Chosen at boot by {@link CognitionStoreSelector}.
 */
@ApplicationScoped
@Typed(PgSkillStore.class)
public class PgSkillStore implements SkillStore {

    private final PgWriteProbe writeProbe;
    private final BundledSkills bundled;
    private final SkillsConfig.Proposals proposals;

    @Inject
    public PgSkillStore(PgWriteProbe writeProbe, BundledSkills bundled, SkillsConfig config) {
        this.writeProbe = writeProbe;
        this.bundled = bundled;
        this.proposals = config.proposals();
    }

    @Override
    @Transactional
    public List<SkillSummary> index() {
        List<SkillSummary> stored = SkillEntity.<SkillEntity> list("state <> ?1", SkillState.ARCHIVED)
                .stream()
                .map(SkillEntity::summary)
                .toList();
        return bundled.mergedIndex(stored);
    }

    @Override
    @Transactional
    public List<SkillInfo> inventory() {
        return bundled.mergedInventory(SkillEntity.inventory());
    }

    @Override
    @Transactional
    public Optional<Skill> get(String name) {
        SkillEntity entity = SkillEntity.findById(name);
        return entity == null ? bundled.get(name)
                : Optional.of(new Skill(entity.name, entity.description, entity.body));
    }

    @Override
    @Transactional
    public Skill save(Skill skill, SkillCreator creator) {
        if (skill.name() == null || skill.name().isBlank()) {
            throw new IllegalArgumentException("Skill name must not be blank");
        }
        SkillEntity known = SkillEntity.findById(skill.name());
        SkillEntity.write(skill, known == null ? creator : creator.over(known.creator()), SkillState.ACTIVE);
        return skill;
    }

    @Override
    @Transactional
    public Skill learn(Skill skill) {
        SkillEntity known = SkillEntity.findById(skill.name());
        boolean waits = known == null || known.state() == SkillState.PROPOSED;
        SkillEntity.write(skill, known == null ? SkillCreator.LEARNED : known.creator(),
                waits ? SkillState.PROPOSED : SkillState.ACTIVE);
        return skill;
    }

    @Override
    @Transactional
    public Skill propose(Skill skill) {
        if (SkillEntity.findById(skill.name()) != null) {
            throw new IllegalStateException("There is a skill named " + skill.name());
        }
        SkillEntity.write(skill, SkillCreator.INSTALLED, SkillState.PROPOSED);
        return skill;
    }

    @Override
    @Transactional
    public boolean accept(String name) {
        return SkillEntity.accept(name);
    }

    @Override
    @Transactional
    public int expireProposals(int days) {
        List<String> expired = SkillEntity.expiredProposals(days);
        expired.forEach(this::delete);
        return expired.size();
    }

    @Override
    @Transactional
    public boolean delete(String name) {
        return SkillEntity.deleteById(name);
    }

    @Override
    @Transactional
    public void recordUse(String name) {
        SkillEntity.recordUse(name, proposals.promoteAfterUses());
    }

    @Override
    @Transactional
    public boolean setPinned(String name, boolean pinned) {
        return SkillEntity.setPinned(name, pinned);
    }

    @Override
    @Transactional
    public boolean setArchived(String name, boolean archived) {
        return SkillEntity.setArchived(name, archived);
    }

    @Override
    @Transactional
    public int sweepLifecycle(int staleAfterDays, int archiveAfterDays) {
        return SkillEntity.sweep(staleAfterDays, archiveAfterDays);
    }

    @Override
    public void verifyWritable() {
        writeProbe.verify(PgWriteProbe.Table.SKILL);
    }
}
