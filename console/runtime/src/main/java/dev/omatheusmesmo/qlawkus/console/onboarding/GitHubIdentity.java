package dev.omatheusmesmo.qlawkus.console.onboarding;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** The public GitHub account fields used to derive the local Git identity. */
@RegisterForReflection
public record GitHubIdentity(String login, Long id, String name, String email) {
}
