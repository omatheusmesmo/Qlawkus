package dev.omatheusmesmo.qlawkus.tool.shell;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.SecretsConfig;
import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import dev.omatheusmesmo.qlawkus.config.WorkspaceConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The startup refusals and the one warning that come with {@code qlawkus.shell.run-as}: the file tools
 * must stay confined, the agent's private directories become owner-only (or startup fails), the
 * workspace cannot live inside them, and the configured keys the run-as user will not receive are named
 * once without their values.
 */
@DisabledOnOs(OS.WINDOWS)
class RunAsStartupCheckTest {

    @TempDir
    Path directory;

    private Path workspace;
    private Path state;
    private Path keystoreDirectory;
    private Path home;
    private RunAsShellFixture fixture;
    private RunAsGitHubCredentials githubCredentials;
    private AgentConfig agentConfig;
    private SecretsConfig secretsConfig;

    @BeforeEach
    void setUp() throws Exception {
        workspace = Files.createDirectories(directory.resolve("workspace")).toRealPath();
        home = Files.createDirectories(directory.resolve("fake-home"));
        state = Files.createDirectories(directory.resolve("agent/state"));
        keystoreDirectory = Files.createDirectories(directory.resolve("agent/keys"));
        Files.setPosixFilePermissions(state, PosixFilePermissions.fromString("rwxrwxr-x"));
        fixture = new RunAsShellFixture(workspace);
        githubCredentials = mock(RunAsGitHubCredentials.class);
        when(githubCredentials.reconcile()).thenReturn(Optional.empty());
        when(githubCredentials.reconcile(any())).thenReturn(Optional.empty());
        when(githubCredentials.reconcile(any(), any())).thenReturn(Optional.empty());
        when(fixture.confinement.isRestrictToWorkspace()).thenReturn(true);
        agentConfig = mock(AgentConfig.class);
        AgentConfig.State stateConfig = mock(AgentConfig.State.class);
        when(stateConfig.root()).thenReturn(state.toString());
        AgentConfig.WorkingMemory memory = mock(AgentConfig.WorkingMemory.class);
        when(memory.root()).thenReturn(directory.resolve("agent/working-memory").toString());
        AgentConfig.Facts facts = mock(AgentConfig.Facts.class);
        when(facts.root()).thenReturn(directory.resolve("agent/facts").toString());
        AgentConfig.Episodic episodic = mock(AgentConfig.Episodic.class);
        when(episodic.root()).thenReturn(directory.resolve("agent/episodic").toString());
        when(agentConfig.state()).thenReturn(stateConfig);
        when(agentConfig.workingMemory()).thenReturn(memory);
        when(agentConfig.facts()).thenReturn(facts);
        when(agentConfig.episodic()).thenReturn(episodic);
        secretsConfig = mock(SecretsConfig.class);
        when(secretsConfig.keystorePath()).thenReturn(keystoreDirectory.resolve("secrets.p12").toString());
    }

    private RunAsStartupCheck check(RunAsLauncher launcher) {
        return new RunAsStartupCheck(launcher, fixture.shellConfig, fixture.confinement,
                fixture.childEnvironment(launcher), githubCredentials, agentConfig, secretsConfig, home);
    }

    private RunAsLauncher working() throws Exception {
        return RunAsShellFixture.launcher(FakeSudo.working(directory, directory.resolve("sudo.log")), "/usr/bin:/bin");
    }

    @Test
    void theWarningNamesTheIgnoredKeysOnceAndNeverTheirValues() throws Exception {
        Optional<String> warning = check(working()).check();

        assertTrue(warning.isPresent());
        String text = warning.get();
        assertFalse(text.contains("GH_TOKEN"), text);
        assertTrue(text.contains("QLAWKUS_TEST_SECRET"), text);
        assertTrue(text.contains("JAVA_HOME"), "an extra env-allowlist name: " + text);
        assertTrue(text.contains("WORKSPACE_FILE_VARIABLE"), "a workspace env file key: " + text);
        assertFalse(text.contains(RunAsShellFixture.CANARY_VALUE), text);
        assertTrue(text.contains("application-owned broker"), text);
        assertFalse(text.contains("PATH,"), "the base names are not ignored keys: " + text);
        assertEquals(1, text.split("run-as is set", -1).length - 1, "one warning, not one per key");
    }

    @Test
    void aHealthyBootLaunchesTheRunAsUserOnceAndStillRemovesLegacyCredentials() throws Exception {
        when(fixture.shellConfig.secretEnv()).thenReturn(Map.of());
        Path runAsHome = Files.createDirectories(directory.resolve("agentdev-home"));
        Path legacy = Files.writeString(runAsHome.resolve(".git-credentials"), "legacy");
        Path log = directory.resolve("once.log");
        RunAsLauncher launcher = new RunAsLauncher(Optional.of("agentdev"), "qlawkus",
                FakeSudo.working(directory, log).toString(), Map.of("PATH", "/usr/bin:/bin"),
                user -> Optional.of(runAsHome.toString()));
        githubCredentials = new RunAsGitHubCredentials(launcher, fixture.childEnvironment(launcher),
                mock(GitHubCommandBroker.class));

        check(launcher).check();
        prepared(launcher);

        assertFalse(Files.exists(legacy));
        assertEquals(1, FakeSudo.invocations(log).stream().filter(line -> line.startsWith("-n ")).count(),
                FakeSudo.invocations(log).toString());
    }

    @Test
    void legacyCredentialsThatCannotBeRemovedRefuseEveryCommand() throws Exception {
        when(fixture.shellConfig.secretEnv()).thenReturn(Map.of());
        Path runAsHome = Files.createDirectories(directory.resolve("linked-home"));
        Files.createSymbolicLink(runAsHome.resolve(".config"), directory.resolve("elsewhere"));
        RunAsLauncher launcher = new RunAsLauncher(Optional.of("agentdev"), "qlawkus",
                FakeSudo.working(directory, directory.resolve("linked.log")).toString(),
                Map.of("PATH", "/usr/bin:/bin"), user -> Optional.of(runAsHome.toString()));
        githubCredentials = new RunAsGitHubCredentials(launcher, fixture.childEnvironment(launcher),
                mock(GitHubCommandBroker.class));

        check(launcher).check();

        RunAsLauncher.LauncherException refused = assertThrows(RunAsLauncher.LauncherException.class,
                () -> prepared(launcher));
        assertTrue(refused.getMessage().contains("could not be removed"), refused.getMessage());
    }

    @Test
    void thereIsNoWarningWhenNothingIsIgnored() throws Exception {
        when(fixture.shellConfig.secretEnv()).thenReturn(Map.of());
        when(fixture.shellConfig.envAllowlist()).thenReturn(List.of("PATH", "HOME", "LC_*"));
        when(fixture.confinement.getWorkspaceEnv()).thenReturn(Map.of());

        assertTrue(check(working()).check().isEmpty());
    }

    @Test
    void localModeReconcilesGitHubCredentialsWithoutRunAsWarnings() {
        assertTrue(check(RunAsLauncher.disabled()).check().isEmpty());
        verify(githubCredentials).reconcile();
    }

    @Test
    void brokenLauncherWithoutGitHubTokenStartsAndLeavesCommandsFailingClosed() throws Exception {
        when(fixture.shellConfig.secretEnv()).thenReturn(Map.of());
        Path refusing = FakeSudo.refusing(directory, directory.resolve("refused.log"),
                "sudo: effective uid is not 0, is /usr/bin/sudo on a file system with the 'nosuid' option set");
        RunAsLauncher failingLauncher = RunAsShellFixture.launcher(refusing, "/usr/bin:/bin");
        ChildEnvironment environment = fixture.childEnvironment(failingLauncher);
        RunAsGitHubCredentials realCredentials = new RunAsGitHubCredentials(
                failingLauncher, environment, mock(GitHubCommandBroker.class));
        RunAsStartupCheck startupCheck = new RunAsStartupCheck(failingLauncher, fixture.shellConfig,
                fixture.confinement, environment, realCredentials, agentConfig, secretsConfig, home);

        assertDoesNotThrow(startupCheck::check);
        assertDoesNotThrow(() -> prepared(failingLauncher));
        assertTrue(failingLauncher.startup(":", directory).problem().orElseThrow().contains("effective uid is not 0"));
    }

    @Test
    void brokenLauncherWithGitHubTokenRefusesEveryCommandNamingTheLauncher() throws Exception {
        Path refusing = FakeSudo.refusing(directory, directory.resolve("refused-with-token.log"),
                "sudo: effective uid is not 0, is /usr/bin/sudo on a file system with the 'nosuid' option set");
        RunAsLauncher failingLauncher = RunAsShellFixture.launcher(refusing, "/usr/bin:/bin");
        ChildEnvironment environment = fixture.childEnvironment(failingLauncher);
        RunAsGitHubCredentials realCredentials = new RunAsGitHubCredentials(
                failingLauncher, environment, mock(GitHubCommandBroker.class));
        RunAsStartupCheck startupCheck = new RunAsStartupCheck(failingLauncher, fixture.shellConfig,
                fixture.confinement, environment, realCredentials, agentConfig, secretsConfig, home);

        startupCheck.check();

        RunAsLauncher.LauncherException refused = assertThrows(RunAsLauncher.LauncherException.class,
                () -> prepared(failingLauncher));
        assertTrue(refused.getMessage().contains("effective uid is not 0"), refused.getMessage());
        assertFalse(refused.getMessage().contains("former GitHub CLI login"), refused.getMessage());
    }

    @Test
    void restrictToWorkspaceFalseRefusesToStart() throws Exception {
        when(fixture.confinement.isRestrictToWorkspace()).thenReturn(false);

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> check(working()).check());

        assertTrue(refused.getMessage().contains("restrict-to-workspace"), refused.getMessage());
    }

    @Test
    void theConfinementItselfRefusesToBeSwitchedOffWithRunAs() throws Exception {
        WorkspaceConfig workspaceConfig = mock(WorkspaceConfig.class);
        when(workspaceConfig.root()).thenReturn(workspace.toString());
        when(workspaceConfig.restrictToWorkspace()).thenReturn(false);
        when(workspaceConfig.envFile()).thenReturn(".qlawkus.env");
        WorkspaceConfinement confinement = new WorkspaceConfinement();
        confinement.workspaceConfig = workspaceConfig;
        confinement.runAs = working();

        IllegalStateException refused = assertThrows(IllegalStateException.class, confinement::init);
        assertTrue(refused.getMessage().contains("run-as"), refused.getMessage());

        when(workspaceConfig.restrictToWorkspace()).thenReturn(true);
        confinement.init();
        assertThrows(IllegalStateException.class, () -> confinement.setRestrictToWorkspace(false));
        assertTrue(confinement.isRestrictToWorkspace());
    }

    @Test
    void withoutRunAsTheConfinementCanStillBeSwitchedOff() throws Exception {
        WorkspaceConfig workspaceConfig = mock(WorkspaceConfig.class);
        when(workspaceConfig.root()).thenReturn(workspace.toString());
        when(workspaceConfig.restrictToWorkspace()).thenReturn(false);
        when(workspaceConfig.envFile()).thenReturn(".qlawkus.env");
        WorkspaceConfinement confinement = new WorkspaceConfinement();
        confinement.workspaceConfig = workspaceConfig;

        confinement.init();

        assertFalse(confinement.isRestrictToWorkspace());
    }

    @Test
    void thePrivateDirectoriesBecomeOwnerOnly() throws Exception {
        check(working()).check();

        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(state)));
    }

    @Test
    void missingPrivateDirectoriesAreCreatedOwnerOnly() throws Exception {
        check(working()).check();

        Path created = directory.resolve("agent/working-memory");
        assertTrue(Files.isDirectory(created));
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(created)));
    }

    @Test
    void theHomeLosesGroupAndOtherReadAndWriteButStaysSearchableForAWorkspaceInside() throws Exception {
        Path home = Files.createDirectories(directory.resolve("home"));
        Files.setPosixFilePermissions(home, PosixFilePermissions.fromString("rwxrwxrwx"));

        RunAsStartupCheck.protectHome(home, Files.createDirectories(home.resolve("workspace")));

        assertEquals("rwx--x--x", PosixFilePermissions.toString(Files.getPosixFilePermissions(home)));
    }

    @Test
    void aHomeThatHidesTheWorkspaceIsOpenedToTheRunAsGroupOnly() throws Exception {
        Files.setPosixFilePermissions(home, PosixFilePermissions.fromString("rwx------"));
        workspace = Files.createDirectories(home.resolve("workspace")).toRealPath();
        doReturn(workspace).when(fixture.confinement).getWorkspacePath();

        RunAsLauncher launcher = unableToWrite(working());
        check(launcher).check();
        prepared(launcher);

        assertEquals("rwx--x---", permissions(home));
        assertEquals(launcher.groupId().orElseThrow(), Files.getAttribute(home, "unix:gid"));
    }

    @Test
    void aWorkspaceThatOnlyTheHomeHidIsNotSharedAgain() throws Exception {
        Files.setPosixFilePermissions(home, PosixFilePermissions.fromString("rwx------"));
        workspace = Files.createDirectories(home.resolve("workspace")).toRealPath();
        doReturn(workspace).when(fixture.confinement).getWorkspacePath();
        Path notes = legacyFile(workspace.resolve("notes.md"));

        RunAsLauncher launcher = unableToWrite(working());
        doReturn(true).when(launcher).canWrite(workspace);
        check(launcher).check();
        prepared(launcher);

        assertEquals("rwx--x---", permissions(home));
        assertEquals("rw-r--r--", permissions(notes));
    }

    @Test
    void aHomeTheRunAsUserAlreadyReachesIsNotChanged() throws Exception {
        Files.setPosixFilePermissions(home, PosixFilePermissions.fromString("rwx--x---"));
        workspace = Files.createDirectories(home.resolve("workspace")).toRealPath();
        doReturn(workspace).when(fixture.confinement).getWorkspacePath();

        RunAsLauncher launcher = working();
        check(launcher).check();
        prepared(launcher);

        assertEquals("rwx--x---", permissions(home));
    }

    @Test
    void aHomeWithoutTheWorkspaceInsideBecomesOwnerOnly() throws Exception {
        Path home = Files.createDirectories(directory.resolve("home"));
        Files.setPosixFilePermissions(home, PosixFilePermissions.fromString("rwxr-xr-x"));

        RunAsStartupCheck.protectHome(home, workspace);

        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(home)));
    }

    @Test
    void aWorkspaceInsideAPrivateDirectoryRefusesToStart() throws Exception {
        when(fixture.confinement.getWorkspacePath()).thenReturn(state.resolve("workspace"));

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> check(working()).check());

        assertTrue(refused.getMessage().contains("contains the workspace"), refused.getMessage());
    }

    @Test
    void aWorkspaceTheRunAsUserCannotWriteIsSharedAtStartup() throws Exception {
        Path notes = legacyFile(workspace.resolve("notes.md"));
        RunAsLauncher launcher = unableToWrite(working());

        check(launcher).check();
        prepared(launcher);

        assertEquals("rw-rw-r--", permissions(notes));
        assertTrue(launcher.environment().containsValue(workspace + "/*"));
    }

    @Test
    void aWorkspaceTheRunAsUserCanAlreadyWriteIsLeftAsItIs() throws Exception {
        Path notes = legacyFile(workspace.resolve("notes.md"));

        RunAsLauncher launcher = working();
        check(launcher).check();
        prepared(launcher);

        assertEquals("rw-r--r--", permissions(notes));
    }

    @Test
    void aWorkspaceThatHoldsTheHomeIsNeverShared() throws Exception {
        Path notes = legacyFile(workspace.resolve("notes.md"));
        home = Files.createDirectories(workspace.resolve("home"));

        RunAsLauncher launcher = unableToWrite(working());
        check(launcher).check();
        prepared(launcher);

        assertEquals("rw-r--r--", permissions(notes));
    }

    @Test
    void aSharingFailureNeverRefusesCommands() throws Exception {
        RunAsLauncher launcher = unableToWrite(working());
        doThrow(new UnsupportedOperationException("no unix attributes")).when(fixture.confinement).envFilePath();

        check(launcher).check();

        assertDoesNotThrow(() -> prepared(launcher));
    }

    @Test
    void theBootDoesNotWaitForTheRunAsUserAndACommandDoes() throws Exception {
        CountDownLatch answered = new CountDownLatch(1);
        RunAsLauncher launcher = spy(working());
        doAnswer(call -> {
            answered.await();
            return new RunAsLauncher.Startup(Optional.empty(), true, true);
        }).when(launcher).startup(any(), any());

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> check(launcher).check());
        CompletableFuture<List<String>> command = CompletableFuture
                .supplyAsync(() -> launcher.command(List.of("/bin/true")));
        CompletableFuture<RunAsLauncher.Launch> withSecrets = CompletableFuture
                .supplyAsync(() -> launcher.launch(List.of("/bin/true"), Map.of("SECRET", "value")));
        assertThrows(TimeoutException.class, () -> command.get(300, TimeUnit.MILLISECONDS));
        assertFalse(withSecrets.isDone());

        answered.countDown();

        assertTrue(command.get(5, TimeUnit.SECONDS).contains("/bin/true"));
        assertTrue(withSecrets.get(5, TimeUnit.SECONDS).command().contains("/bin/true"));
    }

    private static void prepared(RunAsLauncher launcher) {
        launcher.command(List.of("/bin/true"));
    }

    private RunAsLauncher unableToWrite(RunAsLauncher launcher) {
        RunAsLauncher spied = spy(launcher);
        doReturn(false).when(spied).canWrite(workspace);
        doReturn(new RunAsLauncher.Startup(Optional.empty(), true, false)).when(spied).startup(any(), any());
        doReturn(workspace.resolve(".qlawkus.env")).when(fixture.confinement).envFilePath();
        return spied;
    }

    private static Path legacyFile(Path path) throws IOException {
        Files.createFile(path);
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-r--r--"));
        return path;
    }

    private static String permissions(Path path) throws IOException {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
    }
}
