package dev.omatheusmesmo.qlawkus.tool.shell;

import java.util.List;

final class ProcessTree {

    private ProcessTree() {
    }

    /**
     * Kills the process and every process it started. The descendants are snapshotted before the
     * parent dies, because a killed parent's children are re-parented and can no longer be found.
     */
    static void destroyTree(Process process) {
        List<ProcessHandle> descendants = process.descendants().toList();
        process.destroyForcibly();
        descendants.forEach(ProcessHandle::destroyForcibly);
    }
}
