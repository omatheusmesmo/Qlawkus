package dev.omatheusmesmo.qlawkus.console.skillhub;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;

import dev.omatheusmesmo.qlawkus.skill.SkillChanges;
import dev.omatheusmesmo.qlawkus.skill.SkillOrigin;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.SkillSummary;
import dev.omatheusmesmo.qlawkus.tools.skillhub.SkillHubConfig;
import dev.omatheusmesmo.qlawkus.tools.skillhub.SkillUpdates;

/**
 * What the install page shows: the per-call and upload caps and the installed skills with their recorded
 * origin. It is the only part of the page that touches the skill hub's types, so the console registers it only
 * when the skill hub is in the distribution, and {@link SkillInstallConsoleResource} answers 404 without it.
 */
@ApplicationScoped
public class SkillInstallPage {

    private static final long KIB = 1024;

    /** @param files how the files compare with the installed ones, or {@code null} when nobody recorded those */
    public record InstalledSkill(String name, String description, String source, String installedAt,
            boolean updatable, String files, boolean changed) {
    }

    public record Model(List<InstalledSkill> installed, int maxInstalls, long uploadLimit, long uploadLimitKib) {
    }

    private final SkillStore skillStore;
    private final SkillHubConfig config;

    public SkillInstallPage(SkillStore skillStore, SkillHubConfig config) {
        this.skillStore = skillStore;
        this.config = config;
    }

    public Model model() {
        List<InstalledSkill> installed = skillStore.index().stream().map(this::installed).toList();
        long uploadLimit = config.archive().maxBytes();
        return new Model(installed, config.maxInstallsPerCall(), uploadLimit, uploadLimit / KIB);
    }

    private InstalledSkill installed(SkillSummary summary) {
        Optional<SkillOrigin> origin = skillStore.originOf(summary.name());
        String source = origin.map(SkillOrigin::source).orElse(null);
        String installedAt = origin.map(recorded -> Instant.ofEpochMilli(recorded.installedEpochMs()).toString())
                .orElse(null);
        boolean updatable = origin.map(SkillUpdates::fetchable).orElse(false);
        Optional<SkillChanges> changes = skillStore.changesSinceInstall(summary.name());
        String files = changes.map(found -> found.isEmpty() ? "as they were installed" : found.describe()).orElse(null);
        return new InstalledSkill(summary.name(), summary.description(), source, installedAt, updatable, files,
                changes.filter(found -> !found.isEmpty()).isPresent());
    }
}
