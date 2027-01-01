package dev.omatheusmesmo.qlawkus.dto;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** One changed file with its unified diff. {@code oldPath} is set only for a renamed file. */
public record WorkspaceFileChange(String path, String oldPath, Status status, boolean binary, String diff,
        boolean truncated) {

    @RegisterForReflection
    public enum Status {
        ADDED,
        MODIFIED,
        DELETED,
        RENAMED,
        TYPE_CHANGED,
        UNTRACKED
    }
}
