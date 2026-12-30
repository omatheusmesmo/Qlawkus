package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;

/**
 * Administrative operations over the skill store, backing the {@code /api/admin/skills} endpoints.
 */
@ApplicationScoped
public class SkillAdminService {

    private final SkillStore skillStore;

    @Inject
    public SkillAdminService(SkillStore skillStore) {
        this.skillStore = skillStore;
    }

    public List<SkillInfo> listSkills() {
        return skillStore.inventory();
    }

    public Optional<Skill> getSkill(String name) {
        return skillStore.get(name);
    }

    public boolean deleteSkill(String name) {
        return skillStore.delete(name);
    }

    public boolean accept(String name) {
        return skillStore.accept(name);
    }

    public boolean setPinned(String name, boolean pinned) {
        return skillStore.setPinned(name, pinned);
    }
}
