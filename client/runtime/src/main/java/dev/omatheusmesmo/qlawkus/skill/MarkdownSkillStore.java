package dev.omatheusmesmo.qlawkus.skill;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import io.quarkus.arc.DefaultBean;

/**
 * Default {@link SkillStore}: SKILL.md files on disk, no database. This is the Hermes/OpenClaw
 * model and the backend that lets qlawkus run with no database. Delegates to
 * {@link MarkdownSkillFiles}; a pgvector- or hybrid-backed implementation overrides it when
 * {@code qlawkus.cognition.backend} selects one.
 */
@ApplicationScoped
@DefaultBean
public class MarkdownSkillStore implements SkillStore {

    private final MarkdownSkillFiles files;
    private final BundledSkills bundled;
    private final SkillsConfig.Proposals proposals;

    @Inject
    public MarkdownSkillStore(SkillsConfig config, BundledSkills bundled) {
        this.files = new MarkdownSkillFiles(config.roots().stream().map(Path::of).toList());
        this.bundled = bundled;
        this.proposals = config.proposals();
    }

    @Override
    public List<SkillSummary> index() {
        return bundled.mergedIndex(files.index());
    }

    @Override
    public List<SkillInfo> inventory() {
        return bundled.mergedInventory(files.inventory());
    }

    @Override
    public boolean isEmpty() {
        return files.isEmpty() && bundled.isEmpty();
    }

    @Override
    public Optional<Skill> get(String name) {
        return files.get(name).or(() -> bundled.get(name));
    }

    @Override
    public Skill save(Skill skill, SkillCreator creator) {
        return files.save(skill, creator);
    }

    @Override
    public Skill learn(Skill skill) {
        return files.learn(skill);
    }

    @Override
    public boolean accept(String name) {
        return files.accept(name);
    }

    @Override
    public int expireProposals(int days) {
        return files.expireProposals(days);
    }

    @Override
    public boolean delete(String name) {
        return files.delete(name);
    }

    @Override
    public void recordUse(String name) {
        files.recordUse(name, proposals.promoteAfterUses());
    }

    @Override
    public boolean setPinned(String name, boolean pinned) {
        return files.setPinned(name, pinned);
    }

    @Override
    public boolean setArchived(String name, boolean archived) {
        return files.setArchived(name, archived);
    }

    @Override
    public int sweepLifecycle(int staleAfterDays, int archiveAfterDays) {
        return files.sweepLifecycle(staleAfterDays, archiveAfterDays);
    }

    @Override
    public void recordOrigin(String name, SkillOrigin origin) {
        files.recordOrigin(name, origin);
    }

    @Override
    public Optional<SkillOrigin> originOf(String name) {
        return files.originOf(name);
    }

    @Override
    public Optional<SkillScripts> scriptsOf(String name) {
        return files.scriptsOf(name);
    }

    @Override
    public boolean saveScripts(String name, Map<String, byte[]> scripts, String source) {
        return files.saveScripts(name, scripts, source);
    }

    @Override
    public void verifyWritable() {
        files.verifyWritable();
    }
}
