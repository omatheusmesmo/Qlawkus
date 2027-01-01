package dev.omatheusmesmo.qlawkus.tool.shell;

import java.nio.file.Path;

public final class ConfinementFixture {

    private ConfinementFixture() {
    }

    public static WorkspaceConfinement over(Path workspace) {
        WorkspaceConfinement confinement = new WorkspaceConfinement(null, RunAsLauncher.disabled());
        confinement.workspaceRoot = workspace.toString();
        confinement.restrictToWorkspace = true;
        return confinement;
    }
}
