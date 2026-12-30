package dev.omatheusmesmo.qlawkus.store.pg;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.skill.BundledSkills;
import dev.omatheusmesmo.qlawkus.skill.MarkdownSkillFiles;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillOrigin;
import dev.omatheusmesmo.qlawkus.skill.SkillScripts;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.SkillSummary;
import dev.omatheusmesmo.qlawkus.skill.SkillUsage;

/**
 * Hybrid {@link SkillStore}, active when {@code qlawkus.cognition.backend=hybrid}. SKILL.md files
 * are the source of truth (reads and the canonical write); every write is also mirrored into the
 * {@code skill} table so the content is available to pgvector-backed ranking and search later.
 * Chosen at boot by {@link CognitionStoreSelector}.
 */
@ApplicationScoped
@Typed(HybridSkillStore.class)
public class HybridSkillStore implements SkillStore {

    private final MarkdownSkillFiles files;
    private final BundledSkills bundled;
    private final PgWriteProbe writeProbe;
    private final SkillsConfig.Proposals proposals;

    @Inject
    public HybridSkillStore(SkillsConfig config, BundledSkills bundled, PgWriteProbe writeProbe) {
        this.files = new MarkdownSkillFiles(config.roots().stream().map(Path::of).toList());
        this.bundled = bundled;
        this.writeProbe = writeProbe;
        this.proposals = config.proposals();
    }

    @Override
    @Transactional
    public List<SkillSummary> index() {
        Map<String, SkillEntity.Activity> activity = SkillEntity.activity();
        List<SkillSummary> active = new ArrayList<>();
        for (SkillSummary summary : files.index()) {
            SkillEntity.Activity known = activity.get(summary.name());
            if (known == null) {
                active.add(summary);
            } else if (!known.archived()) {
                active.add(new SkillSummary(summary.name(), summary.description(), known.lastActiveAt(), known.pinned()));
            }
        }
        return bundled.mergedIndex(active);
    }

    @Override
    @Transactional
    public List<SkillInfo> inventory() {
        Map<String, SkillInfo> used = SkillEntity.inventory().stream()
                .collect(Collectors.toMap(SkillInfo::name, Function.identity()));
        return bundled.mergedInventory(files.inventory().stream()
                .map(skill -> used.containsKey(skill.name()) ? skill.with(used.get(skill.name())) : skill).toList());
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
    @Transactional
    public Skill save(Skill skill, SkillCreator creator) {
        return mirrored(files.save(skill, creator));
    }

    @Override
    @Transactional
    public Skill learn(Skill skill) {
        return mirrored(files.learn(skill));
    }

    private Skill mirrored(Skill saved) {
        SkillUsage usage = files.usageOf(saved.name());
        SkillEntity.write(saved, usage.creator(), usage.state());
        return saved;
    }

    /** The files know the proposals too, so that none is taken for an active skill once the database is gone. */
    @Override
    @Transactional
    public boolean accept(String name) {
        boolean inFiles = files.accept(name);
        return SkillEntity.accept(name) || inFiles;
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
        boolean removed = files.delete(name);
        SkillEntity.deleteById(name);
        return removed;
    }

    @Override
    @Transactional
    public void recordUse(String name) {
        if (SkillEntity.recordUse(name, proposals.promoteAfterUses())) {
            files.accept(name);
        }
    }

    @Override
    @Transactional
    public boolean setPinned(String name, boolean pinned) {
        return SkillEntity.setPinned(name, pinned);
    }

    /** Only the table, as every other change of the use: the files would keep the skill archived after a use revived it. */
    @Override
    @Transactional
    public boolean setArchived(String name, boolean archived) {
        if (SkillEntity.findById(name) == null) {
            files.get(name).ifPresent(this::mirrored);
        }
        return SkillEntity.setArchived(name, archived);
    }

    @Override
    @Transactional
    public int sweepLifecycle(int staleAfterDays, int archiveAfterDays) {
        return SkillEntity.sweep(staleAfterDays, archiveAfterDays);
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
        writeProbe.verify(PgWriteProbe.Table.SKILL);
    }
}
