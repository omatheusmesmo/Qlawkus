package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import dev.omatheusmesmo.qlawkus.dto.SecurityResult;

/**
 * Interactive sessions go through the run-as launcher when it is enabled: the command line, the scrubbed
 * environment, the kill on close, and a launcher that fails refusing to run the session as the agent.
 */
@EnabledOnOs(OS.LINUX)
class PtySessionRunAsTest {

    static final String CANARY_VALUE = "canary-secret-value-0123456789";

    @TempDir
    Path directory;

    private Path log;
    private Path workspace;
    private PtySessionManager manager;
    private String sessionId;

    @BeforeEach
    void setUp() throws Exception {
        workspace = Files.createDirectories(directory.resolve("workspace"));
        log = directory.resolve("sudo.log");
    }

    @AfterEach
    void closeSession() {
        if (manager != null && sessionId != null) {
            try {
                manager.closeSession(sessionId);
            } catch (IllegalArgumentException alreadyClosed) {
                sessionId = null;
            }
        }
    }

    private PtySessionManager manager(Path sudo) {
        RunAsLauncher launcher = new RunAsLauncher(Optional.of("agentdev"), "qlawkus", sudo.toString(),
                Map.of("PATH", "/usr/bin:/bin", "CANARY_SECRET", CANARY_VALUE), user -> Optional.of("/home/" + user));
        ShellConfig shellConfig = mock(ShellConfig.class);
        when(shellConfig.envAllowlist()).thenReturn(List.of("PATH", "HOME"));
        when(shellConfig.secretEnv()).thenReturn(Map.of("GH_TOKEN", Optional.of(CANARY_VALUE)));
        WorkspaceConfinement confinement = mock(WorkspaceConfinement.class);
        when(confinement.check(any())).thenReturn(new SecurityResult(false, "", "", ""));
        when(confinement.resolveCanonical(any())).thenReturn(workspace);
        when(confinement.getWorkspacePath()).thenReturn(workspace);
        when(confinement.getWorkspaceEnv()).thenReturn(Map.of());
        ChildEnvironment environment = new ChildEnvironment();
        environment.shellConfig = shellConfig;
        environment.workspaceConfinement = confinement;
        environment.runAs = launcher;
        SecretRedactor redactor = mock(SecretRedactor.class);
        when(redactor.redact(any())).thenAnswer(call -> call.getArgument(0));
        PtySessionManager result = new PtySessionManager();
        result.runAs = launcher;
        result.shellConfig = shellConfig;
        result.workspaceConfinement = confinement;
        result.childEnvironment = environment;
        result.secretRedactor = redactor;
        result.workspaceRoot = workspace.toString();
        result.maxSessions = 5;
        result.bufferLines = 1000;
        result.defaultCols = 120;
        result.defaultRows = 40;
        result.defaultPromptPatterns = List.of();
        manager = result;
        return result;
    }

    private String output(String sessionId) {
        return String.join("\n", manager.readSession(sessionId, 0).lines());
    }

    @Test
    void aSessionStartsThroughTheLauncherWithTheScrubbedEnvironment() throws Exception {
        PtySessionManager manager = manager(FakeSudo.working(directory, log));

        sessionId = manager.startSession("echo pty-routed; env", null, null);

        await().atMost(10, TimeUnit.SECONDS).until(() -> output(sessionId).contains("pty-routed"));
        List<String> invocations = FakeSudo.invocations(log);
        assertEquals(1, invocations.size(), invocations.toString());
        assertTrue(invocations.get(0).startsWith("-n -u agentdev /usr/bin/env -i HOME=/home/agentdev "),
                invocations.get(0));
        assertTrue(invocations.get(0).contains("TERM=xterm-256color"), invocations.get(0));
        assertTrue(invocations.get(0).endsWith(" sh -c echo pty-routed; env"), invocations.get(0));
        String shown = output(sessionId);
        assertFalse(shown.contains(CANARY_VALUE), shown);
        assertFalse(shown.contains("GH_TOKEN"), shown);
        assertFalse(shown.contains("CANARY_SECRET"), shown);
    }

    @Test
    void closingASessionKillsItsProcessesThroughTheLauncher() throws Exception {
        PtySessionManager manager = manager(FakeSudo.working(directory, log));
        sessionId = manager.startSession("sleep 300 & echo grandchild=$!; wait", null, null);
        await().atMost(10, TimeUnit.SECONDS).until(() -> output(sessionId).contains("grandchild="));
        String shown = output(sessionId);
        long grandchild = Long
                .parseLong(shown.substring(shown.indexOf("grandchild=") + 11).lines().findFirst().orElseThrow().trim());

        manager.closeSession(sessionId);
        sessionId = null;

        await().atMost(10, TimeUnit.SECONDS).until(() -> ProcessHandle.of(grandchild).map(h -> !h.isAlive()).orElse(true));
        List<String> invocations = FakeSudo.invocations(log);
        assertTrue(invocations.stream().anyMatch(line -> line.contains("/bin/sh -c kill -KILL -- ")
                && line.contains(Long.toString(grandchild))), invocations.toString());
    }

    @Test
    void aMissingLauncherNeverRunsTheSessionAsTheAgent() throws Exception {
        Path marker = directory.resolve("ran-as-the-agent");
        PtySessionManager manager = manager(directory.resolve("no-such-sudo"));

        try {
            sessionId = manager.startSession("touch '" + marker + "'", null, null);
            Thread.sleep(1500);
        } catch (IOException | RuntimeException refused) {
            sessionId = null;
        }

        assertFalse(Files.exists(marker), "the session must never run as the agent when the launcher fails");
    }

    @Test
    void aRefusingLauncherNeverRunsTheSessionAsTheAgent() throws Exception {
        Path marker = directory.resolve("ran-as-the-agent");
        PtySessionManager manager = manager(FakeSudo.refusing(directory, log, "sudo: a password is required"));

        sessionId = manager.startSession("touch '" + marker + "'", null, null);
        await().atMost(10, TimeUnit.SECONDS).until(() -> output(sessionId).contains("a password is required"));

        assertFalse(Files.exists(marker));
        assertEquals(1, FakeSudo.invocations(log).size());
    }
}
