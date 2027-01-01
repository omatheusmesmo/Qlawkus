package dev.omatheusmesmo.qlawkus.tool.shell;

import java.nio.file.Path;

/** A {@link ProjectVerifications} over a workspace, for tests outside this package. */
public final class TestProjectVerifications {

    private TestProjectVerifications() {
    }

    public static ProjectVerifications of(Path workspace, String project, String command) {
        WorkspaceConfinement confinement = new WorkspaceConfinement(null, RunAsLauncher.disabled());
        confinement.workspaceRoot = workspace.toAbsolutePath().normalize().toString();
        confinement.restrictToWorkspace = true;
        return new ProjectVerifications(ProjectVerificationTest.config(command, "30s", 4000, project), confinement,
                TestRedactors.withNoConfiguredSecrets());
    }
}
