package dev.omatheusmesmo.qlawkus.dto;

import java.util.List;

/** The outcome of a worktree call, and the worktrees it is about. */
public record WorktreeResult(boolean success, String message, List<WorktreeInfo> worktrees) {
}
