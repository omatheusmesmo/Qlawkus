package dev.omatheusmesmo.qlawkus.ops.security;

import java.util.List;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * A check whose setting is risky now.
 *
 * @param acknowledged whether the owner accepted this very state
 * @param acknowledgement what the owner said last, also when it was about an earlier state, or null
 */
@RegisterForReflection
public record SecurityFinding(String id, SecurityCheck.Level level, String state, String risk, String action,
        List<String> settings, boolean acknowledged, SecurityAcknowledgement acknowledgement) {

    static SecurityFinding of(SecurityCheck check, String state, SecurityAcknowledgement acknowledgement) {
        return new SecurityFinding(check.id(), check.level(), state, check.risk(), check.action(), check.settings(),
                acknowledgement != null && acknowledgement.state().equals(state), acknowledgement);
    }

    /** One line for the log. */
    String warning() {
        return "security: %s: %s. %s".formatted(id, state, action);
    }
}
