package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import dev.omatheusmesmo.qlawkus.dto.EnvironmentResult;

/**
 * Every process {@link ShellTool} starts goes through the run-as launcher when it is enabled, with a
 * scrubbed environment, and a launcher that fails makes the command fail instead of running it as the
 * agent. A fake {@code sudo} stands in for the real one so the tests need no second user.
 */
@DisabledOnOs(OS.WINDOWS)
class ShellToolRunAsTest {

    static final String CANARY_VALUE = RunAsShellFixture.CANARY_VALUE;

    @TempDir
    Path directory;

    private Path log;
    private RunAsShellFixture fixture;

    @BeforeEach
    void setUp() throws Exception {
        log = directory.resolve("sudo.log");
        fixture = new RunAsShellFixture(Files.createDirectories(directory.resolve("workspace")));
    }

    private static RunAsLauncher launcher(Path sudo, String path) {
        return RunAsShellFixture.launcher(sudo, path);
    }

    private ShellTool tool(RunAsLauncher launcher) {
        return fixture.shellTool(launcher);
    }

    @Test
    void runCommandGoesThroughTheLauncherWithTheScrubbedEnvironment() throws Exception {
        ShellTool tool = tool(launcher(FakeSudo.working(directory, log), "/usr/bin:/bin"));

        CommandResult result = tool.runCommand("echo routed", null, 20);

        assertEquals(0, result.exitCode(), result.toString());
        assertEquals("routed", result.stdout().trim());
        List<String> invocations = FakeSudo.invocations(log);
        assertEquals(1, invocations.size(), invocations.toString());
        assertTrue(invocations.get(0).startsWith("-n -u agentdev /usr/bin/env -i HOME=/home/agentdev "),
                invocations.get(0));
        assertTrue(invocations.get(0).endsWith(" sh -c echo routed"), invocations.get(0));
    }

    @Test
    void aCommandRunForAConversationExportsATokenThatNamesNoConversation() throws Exception {
        ShellTool tool = tool(launcher(FakeSudo.working(directory, log), "/usr/bin:/bin"));

        try (AgentDeliveryContext.Scope ignored = fixture.delivery.scoped("task-0f8e2a6c", "telegram", "chat-1", false)) {
            tool.runCommand("echo routed", null, 20);
        }

        String invocation = FakeSudo.invocations(log).get(0);
        assertTrue(invocation.contains("sh -c export QLAWKUS_CONVERSATION_TOKEN='"), invocation);
        assertTrue(invocation.endsWith("; echo routed"), invocation);
        assertFalse(invocation.contains("task-0f8e2a6c"), invocation);
    }

    @Test
    void aCommandIsToldToUseTheProxyAndSaysWhichConversationItBelongsTo() throws Exception {
        RunAsLauncher launcher = launcher(FakeSudo.working(directory, log), "/usr/bin:/bin");
        launcher.throughProxy(new CommandProxy(4321));
        ShellTool tool = tool(launcher);

        String outside = tool.runCommand("echo $HTTPS_PROXY $http_proxy $NO_PROXY $NODE_USE_ENV_PROXY $MAVEN_OPTS", null, 20)
                .stdout();
        String inside;
        try (AgentDeliveryContext.Scope ignored = fixture.delivery.scoped("task-0f8e2a6c", "telegram", "chat-1", false)) {
            inside = tool.runCommand("echo $QLAWKUS_CONVERSATION_TOKEN $HTTPS_PROXY $https_proxy", null, 20).stdout();
        }

        assertTrue(outside.startsWith("http://127.0.0.1:4321 http://127.0.0.1:4321 localhost,127.0.0.1,::1 1 "
                + "-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=4321 -Dhttps.proxyHost=127.0.0.1 "), outside);
        String[] values = inside.strip().split(" ");
        assertEquals("http://c:" + values[0] + "@127.0.0.1:4321", values[1]);
        assertEquals(values[1], values[2]);
    }

    @Test
    void theCommandSeesOnlyTheBaseVariablesNeverTheAgentsSecretsOrTheWorkspaceFile() throws Exception {
        ShellTool tool = tool(launcher(FakeSudo.working(directory, log), "/usr/bin:/bin"));

        CommandResult result = tool.runCommand("env", null, 20);

        Set<String> names = new HashSet<>();
        for (String line : result.stdout().split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0) {
                names.add(line.substring(0, eq));
            }
        }
        names.removeAll(Set.of("PWD", "OLDPWD", "SHLVL", "_"));
        assertEquals(Set.of("HOME", "PATH", "SHELL", "TMPDIR", "USER"), names, result.stdout());
        assertFalse(result.stdout().contains(CANARY_VALUE), result.stdout());
        assertFalse(result.stdout().contains("GH_TOKEN"), result.stdout());
        assertFalse(result.stdout().contains("GIT_CONFIG"), result.stdout());
    }

    @Test
    void aMissingSudoFailsTheCommandWithoutRunningItAsTheAgent() throws Exception {
        Path marker = directory.resolve("ran-as-the-agent");
        ShellTool tool = tool(launcher(directory.resolve("no-such-sudo"), "/usr/bin:/bin"));

        CommandResult result = tool.runCommand("touch '" + marker + "'", null, 20);

        assertEquals(ShellTool.RUN_AS_FAILURE_EXIT_CODE, result.exitCode(), result.toString());
        assertTrue(result.stderr().contains("run-as"), result.stderr());
        assertFalse(Files.exists(marker), "the command must never run as the agent when the launcher fails");
    }

    @Test
    void sudoRefusingTheCommandFailsItAndIsNeverRetriedWithoutSudo() throws Exception {
        Path marker = directory.resolve("ran-as-the-agent");
        ShellTool tool = tool(launcher(FakeSudo.refusing(directory, log, "sudo: a password is required"), "/usr/bin:/bin"));

        CommandResult result = tool.runCommand("touch '" + marker + "'", null, 20);

        assertEquals(ShellTool.RUN_AS_FAILURE_EXIT_CODE, result.exitCode(), result.toString());
        assertTrue(result.stderr().contains("a password is required"), result.stderr());
        assertTrue(result.stderr().contains("not run"), result.stderr());
        assertFalse(Files.exists(marker));
        assertEquals(1, FakeSudo.invocations(log).size(), "one attempt, no fallback");
    }

    @Test
    void anOrdinaryNonZeroExitOfTheCommandIsNotMistakenForALauncherFailure() throws Exception {
        ShellTool tool = tool(launcher(FakeSudo.working(directory, log), "/usr/bin:/bin"));

        CommandResult result = tool.runCommand("exit 3", null, 20);

        assertEquals(3, result.exitCode());
    }

    @Test
    void theAvailabilityProbeGoesThroughTheLauncherToo() throws Exception {
        ShellTool tool = tool(launcher(FakeSudo.working(directory, log), "/usr/bin:/bin"));

        assertTrue(tool.isCommandAvailable("echo"));

        List<String> invocations = FakeSudo.invocations(log);
        assertEquals(1, invocations.size(), invocations.toString());
        assertTrue(invocations.get(0).endsWith(" sh -c command -v echo"), invocations.get(0));
    }

    @Test
    void anInterruptedProbeDoesNotLeaveTheLauncherProcessRunning() throws Exception {
        Path pidFile = directory.resolve("probe.pid");
        ShellTool tool = tool(launcher(FakeSudo.hanging(directory, pidFile), "/usr/bin:/bin"));

        Thread.currentThread().interrupt();
        boolean available;
        try {
            available = tool.isCommandAvailable("echo");
            assertTrue(Thread.currentThread().isInterrupted(), "the interruption must be preserved");
        } finally {
            Thread.interrupted();
        }

        assertFalse(available);
        await().atMost(10, TimeUnit.SECONDS).until(() -> Files.exists(pidFile)
                && !Files.readString(pidFile).isBlank());
        long pid = Long.parseLong(Files.readString(pidFile).trim());
        await().atMost(10, TimeUnit.SECONDS).until(() -> ProcessHandle.of(pid).map(h -> !h.isAlive()).orElse(true));
    }

    @Test
    void theProbeFailsClosedWithAMissingSudo() {
        ShellTool tool = tool(launcher(directory.resolve("no-such-sudo"), "/usr/bin:/bin"));

        assertFalse(tool.isCommandAvailable("echo"));
    }

    @Test
    void aTimeoutEndsTheWholeTreeThroughTheLauncher() throws Exception {
        ShellTool tool = tool(launcher(FakeSudo.working(directory, log), "/usr/bin:/bin"));
        Path pidFile = directory.resolve("grandchild.pid");

        CommandResult result = tool.runCommand("sleep 300 & echo $! > '" + pidFile + "'; wait", null, 2);

        assertTrue(result.stderr().contains("timed out"), result.toString());
        long grandchild = Long.parseLong(Files.readString(pidFile).trim());
        await().atMost(10, TimeUnit.SECONDS).until(() -> ProcessHandle.of(grandchild).map(h -> !h.isAlive()).orElse(true));
        List<String> invocations = FakeSudo.invocations(log);
        assertTrue(invocations.stream().anyMatch(line -> line.contains("/bin/sh -c kill -KILL -- ")
                && line.contains(Long.toString(grandchild))), invocations.toString());
    }

    @Test
    void listEnvironmentReportsWhatTheRunAsUserSees() throws Exception {
        Path bin = Files.createDirectories(directory.resolve("bin"));
        Path only = bin.resolve("only-for-the-run-as-user");
        Files.writeString(only, "#!/bin/sh\n");
        Files.setPosixFilePermissions(only, PosixFilePermissions.fromString("rwxr-xr-x"));
        ShellTool tool = tool(launcher(FakeSudo.working(directory, log), bin + ":/usr/bin:/bin"));

        EnvironmentResult environment = tool.listEnvironment(true);

        assertEquals("/bin/sh", environment.shell());
        assertTrue(environment.availableCommands().contains("only-for-the-run-as-user"), "PATH of the run-as user");
    }

    @Test
    void theMissingExecutableCheckUsesThePathOfTheRunAsUser() throws Exception {
        Path bin = Files.createDirectories(directory.resolve("bin"));
        Path only = bin.resolve("tool-on-the-run-as-path");
        Files.writeString(only, "#!/bin/sh\n");
        Files.setPosixFilePermissions(only, PosixFilePermissions.fromString("rwxr-xr-x"));
        ShellTool tool = tool(launcher(FakeSudo.working(directory, log), bin.toString()));

        assertTrue(tool.missingExecutable("tool-on-the-run-as-path").isEmpty());
        assertTrue(tool.missingExecutable("sh").isPresent(), "sh is not on the PATH the command would run with");
    }

    @Test
    void withoutRunAsTheLauncherIsOffAndTheToolBehavesAsBefore() {
        ShellTool tool = tool(RunAsLauncher.disabled());

        CommandResult result = tool.runCommand("echo plain", null, 20);

        assertEquals(0, result.exitCode(), result.toString());
        assertEquals("plain", result.stdout().trim());
    }

    @Test
    void listEnvironmentDiscoversUserSpaceToolsFromResolvedPrincipalHome() throws Exception {
        Path principalHome = Files.createDirectories(directory.resolve("principals/alice"));
        Path miseShims = Files.createDirectories(principalHome.resolve(".local/share/mise/shims"));
        Path localBin = Files.createDirectories(principalHome.resolve(".local/bin"));
        Path npmBin = Files.createDirectories(principalHome.resolve(".npm-global/bin"));
        executable(miseShims.resolve("mise-tool"));
        executable(localBin.resolve("pip-user-tool"));
        executable(npmBin.resolve("npm-global-tool"));
        RunAsLauncher aliceLauncher = new RunAsLauncher(Optional.of("alice"), "qlawkus",
                FakeSudo.working(directory, log).toString(),
                Map.of("PATH", "/usr/bin:/bin"),
                user -> "alice".equals(user) ? Optional.of(principalHome.toString()) : Optional.empty());
        ShellTool tool = tool(aliceLauncher);

        EnvironmentResult environment = tool.listEnvironment(true);

        assertTrue(environment.availableCommands().contains("mise-tool"),
                "mise shims must be indexed: " + environment.availableCommands());
        assertTrue(environment.availableCommands().contains("pip-user-tool"),
                "pip --user bin must be indexed: " + environment.availableCommands());
        assertTrue(environment.availableCommands().contains("npm-global-tool"),
                "npm -g bin must be indexed: " + environment.availableCommands());
        assertTrue(tool.missingExecutable("mise-tool").isEmpty());
        assertTrue(tool.missingExecutable("pip-user-tool").isEmpty());
        assertTrue(tool.missingExecutable("npm-global-tool").isEmpty());
    }

    private static void executable(Path file) throws Exception {
        Files.writeString(file, "#!/bin/sh\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
    }
}
