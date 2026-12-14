package dev.omatheusmesmo.qlawkus.tool.shell;

import java.util.List;
import java.util.Optional;

final class ProcessTree {

    private ProcessTree() {
    }

    /**
     * Kills the process and every process it started. The descendants are snapshotted before the
     * parent dies, because a killed parent's children are re-parented and can no longer be found.
     */
    static void destroyTree(Process process) {
        List<ProcessHandle> descendants = handleOf(process).map(handle -> handle.descendants().toList())
                .orElse(List.of());
        process.destroyForcibly();
        descendants.forEach(ProcessHandle::destroyForcibly);
    }

    /**
     * The handle of {@code process}, or empty when it has none. A pty4j process does not implement
     * {@code toHandle}, so its pid is looked up instead.
     */
    static Optional<ProcessHandle> handleOf(Process process) {
        try {
            return Optional.of(process.toHandle());
        } catch (UnsupportedOperationException unsupported) {
            try {
                return ProcessHandle.of(process.pid());
            } catch (UnsupportedOperationException noPid) {
                return Optional.empty();
            }
        }
    }
}
