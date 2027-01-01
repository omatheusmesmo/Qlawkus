package dev.omatheusmesmo.qlawkus.dto;

/** A git worktree as the agent is told about it, with what it holds in words. */
public record WorktreeInfo(String path, String repository, String branch, String baseBranch, String state) {
}
