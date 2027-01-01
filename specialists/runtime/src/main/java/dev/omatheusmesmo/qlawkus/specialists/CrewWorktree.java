package dev.omatheusmesmo.qlawkus.specialists;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * The git worktree a task asked for. {@code repository} is the folder it was asked of; {@code path} and {@code branch}
 * are set while its worktree exists and are {@code null} before it is made and once it was removed as untouched.
 */
@RegisterForReflection
public record CrewWorktree(String repository, String path, String branch) {

    static CrewWorktree asked(String repository) {
        return new CrewWorktree(repository, null, null);
    }

    boolean exists() {
        return path != null;
    }

    public String describe() {
        return exists() ? path + " (branch " + branch + ")" : null;
    }
}
