package dev.omatheusmesmo.qlawkus.tool.worktree;

/** Why a worktree was not made or not removed. The message is written for the model and carries no output of git. */
public class WorktreeException extends RuntimeException {

    public WorktreeException(String message) {
        super(message);
    }
}
