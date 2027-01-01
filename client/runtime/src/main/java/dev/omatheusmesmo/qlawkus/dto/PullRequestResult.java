package dev.omatheusmesmo.qlawkus.dto;

/** Outcome of opening a pull request from a worktree. */
public record PullRequestResult(boolean success, boolean existing, String url, String branch, String message) {
}
