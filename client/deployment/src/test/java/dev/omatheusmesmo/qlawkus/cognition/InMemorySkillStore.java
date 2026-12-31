package dev.omatheusmesmo.qlawkus.cognition;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.SkillSummary;

/** In-memory {@link SkillStore} test double for unit testing skill tools without files or a DB. */
class InMemorySkillStore implements SkillStore {

    private final Map<String, Skill> skills = new LinkedHashMap<>();
    private final Map<String, SkillState> states = new HashMap<>();
    private final Map<String, SkillCreator> creators = new HashMap<>();
    private final Set<String> pinned = new HashSet<>();

    @Override
    public List<SkillSummary> index() {
        return skills.values().stream()
                .filter(skill -> stateOf(skill.name()).isInjected())
                .map(skill -> new SkillSummary(skill.name(), skill.description()))
                .toList();
    }

    @Override
    public Optional<Skill> get(String name) {
        return Optional.ofNullable(skills.get(name));
    }

    @Override
    public List<SkillInfo> inventory() {
        return skills.values().stream()
                .map(skill -> new SkillInfo(skill.name(), skill.description(), stateOf(skill.name()),
                        creators.get(skill.name()), null, null, 0, pinned.contains(skill.name())))
                .toList();
    }

    private SkillState stateOf(String name) {
        return states.getOrDefault(name, SkillState.ACTIVE);
    }

    @Override
    public Skill save(Skill skill, SkillCreator creator) {
        skills.put(skill.name(), skill);
        creators.putIfAbsent(skill.name(), creator);
        return skill;
    }

    @Override
    public Skill learn(Skill skill) {
        if (!skills.containsKey(skill.name())) {
            states.put(skill.name(), SkillState.PROPOSED);
        }
        return save(skill, SkillCreator.LEARNED);
    }

    @Override
    public Skill propose(Skill skill) {
        states.put(skill.name(), SkillState.PROPOSED);
        return save(skill, SkillCreator.INSTALLED);
    }

    @Override
    public boolean accept(String name) {
        return states.replace(name, SkillState.PROPOSED, SkillState.ACTIVE);
    }

    @Override
    public int expireProposals(int days) {
        return 0;
    }

    @Override
    public boolean delete(String name) {
        states.remove(name);
        creators.remove(name);
        pinned.remove(name);
        return skills.remove(name) != null;
    }

    @Override
    public void recordUse(String name) {
        if (skills.containsKey(name)) {
            states.put(name, SkillState.ACTIVE);
        }
    }

    @Override
    public boolean setPinned(String name, boolean pin) {
        if (!skills.containsKey(name)) {
            return false;
        }
        if (pin) {
            pinned.add(name);
        } else {
            pinned.remove(name);
        }
        return true;
    }

    @Override
    public boolean setArchived(String name, boolean archived) {
        if (!skills.containsKey(name) || stateOf(name) == SkillState.PROPOSED || archived && pinned.contains(name)) {
            return false;
        }
        states.put(name, archived ? SkillState.ARCHIVED : SkillState.ACTIVE);
        return true;
    }

    @Override
    public int sweepLifecycle(int staleAfterDays, int archiveAfterDays) {
        int changed = 0;
        for (String name : skills.keySet()) {
            if (pinned.contains(name)) {
                continue;
            }
            if (states.put(name, SkillState.ARCHIVED) != SkillState.ARCHIVED) {
                changed++;
            }
        }
        return changed;
    }

    @Override
    public void verifyWritable() {
    }
}
