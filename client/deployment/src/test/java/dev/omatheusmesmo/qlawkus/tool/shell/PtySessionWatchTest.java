package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import dev.omatheusmesmo.qlawkus.dto.SessionInfo;
import dev.omatheusmesmo.qlawkus.dto.WatchedSessionOutput;
import dev.omatheusmesmo.qlawkus.guard.canary.Canary;

@EnabledOnOs(OS.LINUX)
class PtySessionWatchTest {

    private static final String SECRET = "super-secret-value-12345";

    @TempDir
    Path directory;

    private PtySessionManager manager;
    private Canary canary;
    private String sessionId;

    @AfterEach
    void cleanUp() {
        if (manager != null && sessionId != null) {
            try {
                manager.closeSession(sessionId);
            } catch (IllegalArgumentException alreadyClosed) {
                sessionId = null;
            }
        }
    }

    private PtySessionManager manager(int bufferLines) throws Exception {
        Path workspace = Files.createDirectories(directory.resolve("workspace"));
        canary = new Canary(true, directory.resolve("state/guard/canary"));
        RunAsLauncher launcher = new RunAsLauncher(Optional.empty(), "qlawkus", "/usr/bin/sudo",
                Map.of("PATH", "/usr/bin:/bin"), user -> Optional.of("/home/" + user));
        ShellConfig shellConfig = mock(ShellConfig.class);
        when(shellConfig.envAllowlist()).thenReturn(List.of("PATH", "HOME"));
        when(shellConfig.secretEnv()).thenReturn(Map.of("MY_TOKEN", Optional.of(SECRET)));
        WorkspaceConfinement confinement = mock(WorkspaceConfinement.class);
        when(confinement.confineWorkdir(any())).thenReturn(ConfinedPath.allowed(workspace, ""));
        when(confinement.getWorkspacePath()).thenReturn(workspace);
        when(confinement.getWorkspaceEnv()).thenReturn(Map.of());
        ChildEnvironment environment = new ChildEnvironment(shellConfig, confinement, launcher,
                RunAsShellFixture.githubConnection(shellConfig));
        SecretRedactor redactor = new SecretRedactor(environment, canary);
        PtySessionManager result = new PtySessionManager(null, shellConfig, confinement, environment, redactor, launcher);
        result.workspaceRoot = workspace.toString();
        result.maxSessions = 5;
        result.bufferLines = bufferLines;
        result.defaultCols = 120;
        result.defaultRows = 40;
        result.defaultPromptPatterns = List.of();
        manager = result;
        return result;
    }

    @Test
    void masksConfiguredSecretAndPlantedCanary() throws Exception {
        PtySessionManager pty = manager(100);
        String planted = canary.value().orElseThrow();
        sessionId = pty.startSession("printf 'secret=%s\\ncanary=%s\\n' '" + SECRET + "' '" + planted + "'; sleep 10",
                null, null);

        await().atMost(5, TimeUnit.SECONDS).until(() -> pty.watch(sessionId, 0).lines().size() >= 2);
        WatchedSessionOutput watched = pty.watch(sessionId, 0);
        String joined = String.join("\n", watched.lines());

        assertFalse(joined.contains(SECRET), joined);
        assertFalse(joined.contains(planted), joined);
        assertTrue(joined.contains("secret=" + SecretRedactor.MASK), joined);
        assertTrue(joined.contains("canary=" + SecretRedactor.MASK), joined);
        assertEquals("running", watched.status());
        assertEquals(0, watched.droppedLines());
    }

    @Test
    void doesNotMoveLastActivityOrClearPromptDetected() throws Exception {
        PtySessionManager pty = manager(100);
        sessionId = pty.startSession("echo 'ready> '; sleep 10", null, List.of("ready> "));

        await().atMost(5, TimeUnit.SECONDS).until(() -> !pty.watch(sessionId, 0).lines().isEmpty());
        long activityBefore = sessionInfo(pty, sessionId).lastActivityMs();
        Thread.sleep(25);

        WatchedSessionOutput watched = pty.watch(sessionId, 0);
        long activityAfter = sessionInfo(pty, sessionId).lastActivityMs();

        assertEquals(activityBefore, activityAfter, "watch must not move lastActivity");
        assertTrue(Instant.ofEpochMilli(activityAfter).equals(Instant.ofEpochMilli(activityBefore)));
        assertTrue(pty.readSession(sessionId, 0).promptDetected(), "watch must not clear promptDetected");
        assertFalse(watched.lines().isEmpty());
    }

    @Test
    void reportsDroppedLinesAndAdvancesOffsetWhenBufferOverflows() throws Exception {
        PtySessionManager pty = manager(3);
        sessionId = pty.startSession("for i in 1 2 3 4 5; do echo line-$i; done; sleep 10", null, null);

        await().atMost(5, TimeUnit.SECONDS).until(() -> pty.watch(sessionId, 0).nextOffset() >= 5);
        WatchedSessionOutput watched = pty.watch(sessionId, 0);

        assertEquals(2, watched.droppedLines());
        assertEquals(List.of("line-3", "line-4", "line-5"), watched.lines());
        assertEquals(5, watched.nextOffset());

        WatchedSessionOutput tail = pty.watch(sessionId, watched.nextOffset());
        assertTrue(tail.lines().isEmpty());
        assertEquals(0, tail.droppedLines());
        assertEquals(5, tail.nextOffset());
    }

    @Test
    void reportsExitedStatusAndThrowsWhenClosed() throws Exception {
        PtySessionManager pty = manager(100);
        sessionId = pty.startSession("echo done", null, null);

        await().atMost(5, TimeUnit.SECONDS).until(() -> "exited".equals(pty.watch(sessionId, 0).status()));
        WatchedSessionOutput watched = pty.watch(sessionId, 0);
        assertEquals("exited", watched.status());
        assertTrue(String.join("\n", watched.lines()).contains("done"));

        String closedId = sessionId;
        pty.closeSession(closedId);
        sessionId = null;
        assertThrows(IllegalArgumentException.class, () -> pty.watch(closedId, 0));
    }

    private static SessionInfo sessionInfo(PtySessionManager pty, String id) {
        return pty.listSessions().stream()
                .filter(info -> info.sessionId().equals(id))
                .findFirst()
                .orElseThrow();
    }
}
