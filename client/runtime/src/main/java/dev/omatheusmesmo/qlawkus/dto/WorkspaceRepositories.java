package dev.omatheusmesmo.qlawkus.dto;

import java.util.List;

/** Git repositories under the workspace, as paths relative to it. */
public record WorkspaceRepositories(List<String> repositories, boolean truncated) {
}
