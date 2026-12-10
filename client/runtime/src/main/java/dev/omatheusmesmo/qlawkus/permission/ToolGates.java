package dev.omatheusmesmo.qlawkus.permission;

import java.util.Map;
import java.util.Optional;

/**
 * Tools that do what another tool does by another route, and so answer to the owner's decisions about it. A job
 * is the shell command run in the background: whatever the owner set for {@code runCommand} (an exception in the
 * matrix, a place in {@code qlawkus.approval.tools}, an extension requirement) also holds for {@code startJob},
 * unless the owner decided for {@code startJob} itself. Without this link, denying the command tool would leave
 * the same command open as a job.
 */
public final class ToolGates {

    private static final Map<String, String> LIKE = Map.of("startJob", "runCommand");

    private ToolGates() {
    }

    /** The tool whose decisions {@code tool} also follows, or empty when it stands alone. */
    public static Optional<String> likeOf(String tool) {
        return Optional.ofNullable(LIKE.get(tool));
    }
}
