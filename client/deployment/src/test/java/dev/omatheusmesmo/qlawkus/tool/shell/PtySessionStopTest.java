package dev.omatheusmesmo.qlawkus.tool.shell;

import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import dev.omatheusmesmo.qlawkus.dto.SecurityResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Closing an interactive session started through pty4j without run-as ends every process the shell
 * started, not only the shell itself. The child leads a session of its own,
 * so neither the hang-up of the terminal nor a kill of the shell's group reaches it.
 */
@EnabledOnOs(OS.LINUX)
class PtySessionStopTest {

    @TempDir
    Path directory;

    private PtySessionManager manager;
    private String sessionId;
    private long grandchild = -1;

    @AfterEach
    void cleanUp() {
        if (manager != null && sessionId != null) {
            try {
                manager.closeSession(sessionId);
            } catch (IllegalArgumentException alreadyClosed) {
                sessionId = null;
            }
        }
        if (grandchild > 0) {
            ProcessHandle.of(grandchild).ifPresent(ProcessHandle::destroyForcibly);
        }
    }

    private PtySessionManager manager() throws Exception {
        Path workspace = Files.createDirectories(directory.resolve("workspace"));
        RunAsLauncher launcher = new RunAsLauncher(Optional.empty(), "qlawkus", "/usr/bin/sudo",
                Map.of("PATH", "/usr/bin:/bin"), user -> Optional.of("/home/" + user));
        ShellConfig shellConfig = mock(ShellConfig.class);
        when(shellConfig.envAllowlist()).thenReturn(List.of("PATH", "HOME"));
        when(shellConfig.secretEnv()).thenReturn(Map.of());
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

    private String output() {
        return String.join("\n", manager.readSession(sessionId, 0).lines());
    }

    @Test
    void closingASessionWithoutRunAsKillsTheProcessesTheShellStarted() throws Exception {
        PtySessionManager manager = manager();
        sessionId = manager.startSession("setsid nohup sleep 300 >/dev/null 2>&1 & echo grandchild=$!; wait", null, null);
        await().atMost(10, TimeUnit.SECONDS).until(() -> output().contains("grandchild="));
        String shown = output();
        grandchild = Long.parseLong(shown.substring(shown.indexOf("grandchild=") + 11).lines().findFirst().orElseThrow().trim());

        manager.closeSession(sessionId);
        sessionId = null;

        await().atMost(10, TimeUnit.SECONDS).until(() -> ProcessHandle.of(grandchild).map(h -> !h.isAlive()).orElse(true));
    }
}
