package dev.omatheusmesmo.qlawkus.dto;

import java.util.List;

/** What a repository holds that its last commit does not. {@code truncated} says that something was left out. */
public record WorkspaceDiffView(String repository, List<WorkspaceFileChange> files, boolean truncated) {
}
