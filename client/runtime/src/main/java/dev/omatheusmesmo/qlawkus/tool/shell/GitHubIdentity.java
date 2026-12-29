package dev.omatheusmesmo.qlawkus.tool.shell;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** The public GitHub account fields used to derive the local Git identity. */
@RegisterForReflection
public record GitHubIdentity(String login, Long id, String name, String email) {
}
