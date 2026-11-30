package dev.omatheusmesmo.qlawkus.tool.shell;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * With run-as enabled the child environment is the launcher's and nothing else: no secret pass-through,
 * no GitHub credential helper wiring, no workspace env file, no allowlisted variable of the agent.
 */
class ChildEnvironmentRunAsTest {

    @TempDir
    Path directory;

    @Test
    void theEnvironmentIsExactlyTheLaunchersAndCarriesNoSecretOrWorkspaceVariable() throws Exception {
        RunAsShellFixture fixture = new RunAsShellFixture(Files.createDirectories(directory.resolve("workspace")));
        RunAsLauncher launcher = RunAsShellFixture.launcher(Path.of(RunAsLauncher.SUDO), "/usr/bin:/bin");

        Map<String, String> environment = fixture.childEnvironment(launcher).build();

        assertEquals(launcher.environment(), environment);
        assertFalse(environment.containsKey("GH_TOKEN"));
        assertFalse(environment.containsKey("QLAWKUS_TEST_SECRET"));
        assertFalse(environment.containsKey("WORKSPACE_FILE_VARIABLE"));
        assertFalse(environment.keySet().stream().anyMatch(name -> name.startsWith("GIT_")), environment.toString());
        assertFalse(environment.containsValue(RunAsShellFixture.CANARY_VALUE));
    }

    @Test
    void theConfiguredSecretsAreReportedAsIgnoredSoTheyCanBeNamedInTheWarning() throws Exception {
        RunAsShellFixture fixture = new RunAsShellFixture(Files.createDirectories(directory.resolve("workspace")));
        RunAsLauncher launcher = RunAsShellFixture.launcher(Path.of(RunAsLauncher.SUDO), "/usr/bin:/bin");

        assertEquals(Set.of("GH_TOKEN", "QLAWKUS_TEST_SECRET"),
                fixture.childEnvironment(launcher).configuredSecrets().keySet());
    }

    @Test
    void withoutRunAsTheBuilderIsUnchanged() throws Exception {
        RunAsShellFixture fixture = new RunAsShellFixture(Files.createDirectories(directory.resolve("workspace")));

        Map<String, String> environment = fixture.childEnvironment(RunAsLauncher.disabled()).build();

        assertEquals(RunAsShellFixture.CANARY_VALUE, environment.get("GH_TOKEN"));
        assertEquals(RunAsShellFixture.CANARY_VALUE, environment.get("WORKSPACE_FILE_VARIABLE"));
        assertEquals("2", environment.get("GIT_CONFIG_COUNT"));
    }
}
