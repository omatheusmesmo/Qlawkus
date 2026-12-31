package dev.omatheusmesmo.qlawkus.tools.skillhub;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.ops.security.SecurityCheck;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityChecks;

/** Whether a skill from the internet becomes part of the prompt without the owner seeing it. */
@ApplicationScoped
class SkillHubSecurityChecks implements SecurityChecks {

    private final SkillHubConfig config;

    @Inject
    SkillHubSecurityChecks(SkillHubConfig config) {
        this.config = config;
    }

    @Override
    public List<SecurityCheck> checks() {
        return List.of(new SecurityCheck("skill-install-unreviewed", SecurityCheck.Level.HIGH,
                "The agent installs skills from the internet without showing them to you, unless its check finds something.",
                "Set qlawkus.skill-hub.approval-mode=hitl",
                List.of("qlawkus.skill-hub.enabled", "qlawkus.skill-hub.approval-mode"),
                () -> SecurityCheck.when(
                        config.enabled() && config.approvalMode() == SkillHubConfig.ApprovalMode.YOLO,
                        "approval-mode=yolo")));
    }
}
