package dev.omatheusmesmo.qlawkus.store.pg;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.skill.BundledSkills;
import dev.omatheusmesmo.qlawkus.skill.MarkdownSkillFiles;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillOrigin;
import dev.omatheusmesmo.qlawkus.skill.SkillScripts;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.SkillSummary;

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

    @Inject
    public HybridSkillStore(SkillsConfig config, BundledSkills bundled, PgWriteProbe writeProbe) {
        this.files = new MarkdownSkillFiles(config.roots().stream().map(Path::of).toList());
        this.bundled = bundled;
        this.writeProbe = writeProbe;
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
    public boolean isEmpty() {
        return files.isEmpty() && bundled.isEmpty();
    }

    @Override
    public Optional<Skill> get(String name) {
        return files.get(name).or(() -> bundled.get(name));
    }

    @Override
    @Transactional
    public Skill save(Skill skill) {
        Skill saved = files.save(skill);
        SkillEntity.upsert(saved.name(),
                saved.description() == null ? "" : saved.description(),
                saved.body() == null ? "" : saved.body());
        return saved;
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
        SkillEntity.recordUse(name);
    }

    @Override
    @Transactional
    public boolean setPinned(String name, boolean pinned) {
        return SkillEntity.setPinned(name, pinned);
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
