package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import io.quarkus.logging.Log;

/**
 * Administrative operations over the skill store, backing the {@code /api/admin/skills} endpoints.
 */
@ApplicationScoped
public class SkillAdminService {

    private final SkillStore skillStore;
    private final SkillMerges merges;

    @Inject
    public SkillAdminService(SkillStore skillStore, SkillMerges merges) {
        this.skillStore = skillStore;
        this.merges = merges;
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

    /** Accepts a proposal, and archives the skills it replaces. */
    public boolean accept(String name) {
        if (!skillStore.accept(name)) {
            return false;
        }
        try {
            merges.settle(skillStore);
        } catch (RuntimeException e) {
            Log.warnf("Skill accepted: %s. What it replaces is archived by the next curation: %s", name, e.getMessage());
        }
        return true;
    }

    /** Archives a skill or puts it back. One that comes back is not merged again into the skill that had replaced it. */
    public boolean setArchived(String name, boolean archived) {
        boolean done = skillStore.setArchived(name, archived);
        if (done && !archived) {
            merges.keepApart(name, skillStore);
        }
        return done;
    }

    public boolean setPinned(String name, boolean pinned) {
        return skillStore.setPinned(name, pinned);
    }
}
