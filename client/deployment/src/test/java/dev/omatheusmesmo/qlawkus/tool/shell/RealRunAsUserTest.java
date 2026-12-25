package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.CommandResult;

/**
 * The real boundary, with a second operating system user. It runs only where {@code sudo -n -u <user> true}
 * succeeds for the user named by the {@code QLAWKUS_TEST_RUN_AS} environment variable (default
 * {@code agentdev}), as it does in the published image and a prepared CI job, and is skipped on a
 * development machine without that user. Only fake canary values are used.
 */
@EnabledIf("runAsUserIsAvailable")
class RealRunAsUserTest {

    static final String CANARY = "canary-secret-value-0123456789";

    static String runAsUser() {
        String configured = System.getenv("QLAWKUS_TEST_RUN_AS");
        return configured == null || configured.isBlank() ? "agentdev" : configured.strip();
    }

    static boolean runAsUserIsAvailable() {
        try {
            if (runAsUser().equals(System.getProperty("user.name"))) {
                return false;
            }
            Process process = new ProcessBuilder(RunAsLauncher.SUDO_PATH, "-n", "-u", runAsUser(), "/usr/bin/true")
                    .redirectErrorStream(true).start();
            return process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (Exception unavailable) {
            return false;
        }
    }

    @TempDir
    Path directory;

    private Path stateDirectory;
    private RunAsLauncher launcher;
    private ShellTool tool;

    @BeforeEach
    void setUp() throws Exception {
        Path workspace = Files.createDirectories(directory.resolve("workspace"));
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.setPosixFilePermissions(workspace, PosixFilePermissions.fromString("rwxrwxrwx"));
        stateDirectory = Files.createDirectories(directory.resolve("state"));
        Files.setPosixFilePermissions(stateDirectory, PosixFilePermissions.fromString("rwx------"));
        Files.writeString(stateDirectory.resolve("canary.txt"), CANARY);
        launcher = new RunAsLauncher(Optional.of(runAsUser()), System.getProperty("user.name"), RunAsLauncher.SUDO_PATH,
                Map.of("PATH", System.getenv("PATH"), "CANARY_SECRET", CANARY, "LLM_API_KEY", CANARY),
                RunAsLauncher::homeFromPasswd);
        tool = new RunAsShellFixture(workspace).shellTool(launcher);
    }

    @Test
    void theCommandRunsAsAnotherUserWithoutTheAgentsEnvironment() {
        CommandResult identity = tool.runCommand("id -un; env", null, 30);

        assertEquals(0, identity.exitCode(), identity.toString());
        assertTrue(identity.stdout().startsWith(runAsUser() + "\n"), identity.stdout());
        assertNotEquals(System.getProperty("user.name"), identity.stdout().lines().findFirst().orElse(""));
        assertFalse(identity.stdout().contains(CANARY), identity.stdout());
        assertFalse(identity.stdout().contains("CANARY_SECRET"), identity.stdout());
        assertFalse(identity.stdout().contains("LLM_API_KEY"), identity.stdout());
    }

    @Test
    void theCommandCannotReadTheAgentsStateDirectory() {
        CommandResult read = tool.runCommand("cat '" + stateDirectory.resolve("canary.txt") + "'", null, 30);

        assertNotEquals(0, read.exitCode(), read.toString());
        assertFalse(read.stdout().contains(CANARY), read.toString());
        assertFalse(read.stderr().contains(CANARY), read.toString());
    }

    @Test
    void theCommandCannotReadTheAgentsProcessEnvironment() {
        CommandResult read = tool.runCommand("cat /proc/" + ProcessHandle.current().pid() + "/environ", null, 30);

        assertNotEquals(0, read.exitCode(), read.toString());
    }

    @Test
    void aTimeoutKillsProcessesOwnedByTheOtherUser() throws Exception {
        Path pidFile = directory.resolve("workspace/grandchild.pid");

        CommandResult result = tool.runCommand("sleep 300 & echo $! > '" + pidFile + "'; wait", null, 3);

        assertTrue(result.stderr().contains("timed out"), result.toString());
        long grandchild = Long.parseLong(Files.readString(pidFile).trim());
        await().atMost(15, TimeUnit.SECONDS).until(() -> ProcessHandle.of(grandchild).map(h -> !h.isAlive()).orElse(true));
    }

    @Test
    void aSecretReachesTheRealUsersCommandOverStandardInputAndNotOnItsCommandLine() throws Exception {
        RunAsLauncher.Launch launch = launcher.launch(List.of("/bin/sh", "-c",
                "printf %s \"$MCP_SECRET\""),
                Map.of("MCP_SECRET", CANARY));
        Process process = new ProcessBuilder(launch.command()).redirectErrorStream(true).start();
        launch.feed(process);
        process.getOutputStream().close();

        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertTrue(process.waitFor(30, TimeUnit.SECONDS));
        assertEquals(CANARY, output);
        assertFalse(String.join(" ", launch.command()).contains(CANARY));
    }
}
