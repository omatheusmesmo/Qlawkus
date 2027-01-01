package dev.omatheusmesmo.qlawkus.tool.worktree;

import java.time.Instant;

/**
 * A git worktree made by {@link GitWorktrees}. {@code base} is the commit it started at and {@code baseBranch} the
 * branch the repository had checked out then, {@code null} when its head was detached. {@code holder} names the
 * task it was made for, {@code null} for one made by hand, and {@code active} says that task is still running.
 */
public record Worktree(String path, String repository, String base, String baseBranch, String branch, String holder,
        boolean active, Instant createdAt) {

    Worktree withActive(boolean value) {
        return new Worktree(path, repository, base, baseBranch, branch, holder, value, createdAt);
    }
}
