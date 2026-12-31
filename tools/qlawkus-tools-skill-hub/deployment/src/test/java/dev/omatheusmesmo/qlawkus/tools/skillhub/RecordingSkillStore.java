package dev.omatheusmesmo.qlawkus.tools.skillhub;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillChanges;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillOrigin;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.SkillSummary;

/** Test double for {@link SkillStore}: records saved skills and their origins in memory; the rest are no-ops. */
class RecordingSkillStore implements SkillStore {

    final Map<String, Skill> saved = new LinkedHashMap<>();
    final Map<String, SkillCreator> creators = new LinkedHashMap<>();
    final Map<String, SkillOrigin> origins = new LinkedHashMap<>();
    final Map<String, Map<String, byte[]>> scripts = new LinkedHashMap<>();
    final Map<String, String> scriptSources = new LinkedHashMap<>();
    boolean failScripts;
    boolean keepsNoOrigin;
    SkillChanges changes;

    @Override
    public List<SkillSummary> index() {
        return saved.values().stream().map(s -> new SkillSummary(s.name(), s.description())).toList();
    }

    @Override
    public Optional<SkillChanges> changesSinceInstall(String name) {
        return Optional.ofNullable(changes);
    }

    @Override
    public Optional<Skill> get(String name) {
        return Optional.ofNullable(saved.get(name));
    }

    @Override
    public List<SkillInfo> inventory() {
        return saved.values().stream().map(s -> new SkillInfo(s.name(), s.description(), SkillState.ACTIVE,
                creators.get(s.name()), null, null, 0, false)).toList();
    }

    @Override
    public Skill learn(Skill skill) {
        return save(skill, SkillCreator.LEARNED);
    }

    @Override
    public boolean accept(String name) {
        return false;
    }

    @Override
    public int expireProposals(int days) {
        return 0;
    }

    @Override
    public Skill save(Skill skill, SkillCreator creator) {
        saved.put(skill.name(), skill);
        creators.put(skill.name(), creator);
        origins.remove(skill.name());
        return skill;
    }

    @Override
    public boolean delete(String name) {
        origins.remove(name);
        return saved.remove(name) != null;
    }

    @Override
    public void recordUse(String name) {
    }

    @Override
    public boolean setPinned(String name, boolean pinned) {
        return saved.containsKey(name);
    }

    @Override
    public boolean setArchived(String name, boolean archived) {
        return false;
    }

    @Override
    public int sweepLifecycle(int staleAfterDays, int archiveAfterDays) {
        return 0;
    }

    @Override
    public void verifyWritable() {
    }

    @Override
    public boolean saveScripts(String name, Map<String, byte[]> files, String source) {
        if (failScripts) {
            throw new IllegalStateException("disk full");
        }
        scripts.put(name, files);
        scriptSources.put(name, source);
        return true;
    }

    @Override
    public void recordOrigin(String name, SkillOrigin origin) {
        if (!keepsNoOrigin) {
            origins.put(name, origin);
        }
    }

    @Override
    public Optional<SkillOrigin> originOf(String name) {
        return Optional.ofNullable(origins.get(name));
    }
}
