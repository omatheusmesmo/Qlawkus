package dev.omatheusmesmo.qlawkus.tools.skillhub;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillChanges;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillOrigin;
import dev.omatheusmesmo.qlawkus.skill.SkillScripts;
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
    private final Map<String, Path> folders = new HashMap<>();
    boolean failScripts;
    boolean keepsNoOrigin;
    SkillChanges changes;
    /** Where scripts are written too, for a test that reads them back. */
    Path directory;
    /** Whether those scripts are the owner's and did not come with the skill. */
    boolean ownScripts;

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
    public Skill propose(Skill skill) {
        return save(skill, SkillCreator.INSTALLED);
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
        if (directory != null) {
            write(directory.resolve(name + "-" + scriptSources.size() + "-" + System.nanoTime()), name, files);
        }
        return true;
    }

    private void write(Path folder, String name, Map<String, byte[]> files) {
        try {
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                Path target = folder.resolve(file.getKey()).normalize();
                if (!target.startsWith(folder)) {
                    throw new IllegalArgumentException("Invalid script path: " + file.getKey());
                }
                Files.createDirectories(target.getParent());
                Files.write(target, file.getValue());
            }
            folders.put(name, folder);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public Optional<SkillScripts> scriptsOf(String name) {
        return Optional.ofNullable(folders.get(name)).filter(Files::isDirectory)
                .map(folder -> new SkillScripts(folder, !ownScripts));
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
