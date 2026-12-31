package dev.omatheusmesmo.qlawkus.skill;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.ops.security.SecurityCheck;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityChecks;

/** Whether a skill that came from outside still has the files that were installed. */
@ApplicationScoped
class SkillSecurityChecks implements SecurityChecks {

    private static final int MAX_NAMED = 5;

    private final SkillStore skills;

    @Inject
    SkillSecurityChecks(SkillStore skills) {
        this.skills = skills;
    }

    @Override
    public List<SecurityCheck> checks() {
        return List.of(new SecurityCheck("skill-files-changed", SecurityCheck.Level.HIGH,
                "Files of a skill were changed after it was installed, and not through the agent.",
                "Open the page that installs skills in the console, and update the skill or accept its files",
                List.of(), this::changed));
    }

    private Optional<String> changed() {
        List<String> changed = skills.inventory().stream().filter(skill -> skill.creator() != SkillCreator.BUNDLED)
                .map(SkillInfo::name).filter(name -> skills.changesSinceInstall(name).filter(it -> !it.isEmpty()).isPresent())
                .toList();
        return SecurityCheck.when(!changed.isEmpty(), "skills=" + changed.stream().limit(MAX_NAMED)
                .collect(Collectors.joining(","))
                + (changed.size() > MAX_NAMED ? ",and " + (changed.size() - MAX_NAMED)
                        + " more" : ""));
    }
}
