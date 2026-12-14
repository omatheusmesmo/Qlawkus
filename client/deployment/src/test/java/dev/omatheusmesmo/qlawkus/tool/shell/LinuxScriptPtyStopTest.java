package dev.omatheusmesmo.qlawkus.tool.shell;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.awaitility.Awaitility.await;

/**
 * Stopping a native terminal without run-as ends every process of its session, including one that
 * has left its parent. The orphan is reparented, so only the process group still reaches it. It ignores
 * SIGHUP, because the session leader's exit hangs up its group and would kill a plain sleep either way.
 */
@EnabledIf("scriptIsInstalled")
class LinuxScriptPtyStopTest {

    static boolean scriptIsInstalled() {
        return "Linux".equals(System.getProperty("os.name")) && Files.isExecutable(Path.of("/usr/bin/script"))
                && Files.isExecutable(Path.of("/usr/bin/stty")) && Files.isExecutable(Path.of("/usr/bin/tty"))
                && Files.isExecutable(Path.of("/usr/bin/bash"));
    }

    @TempDir
    Path directory;

    @Test
    void stopKillsAGrandchildThatIgnoresTheHangUpOfItsLeader() throws Exception {
        Path pidFile = directory.resolve("orphan.pid");
        AtomicLong orphan = new AtomicLong(-1);
        PtyConnection connection = LinuxScriptPty.start(
                "(nohup sleep 300 >/dev/null 2>&1 & echo $! > " + pidFile + "); sleep 300",
                directory.toFile(), Map.of("PATH", "/usr/bin:/bin", "TERM", "xterm-256color"), 80, 24);
        try {
            await().atMost(10, TimeUnit.SECONDS)
                    .until(() -> readPid(pidFile, orphan) && !descendsFrom(connection, orphan.get()));
            connection.stop().run();
            await().atMost(5, TimeUnit.SECONDS).until(() -> !isAlive(orphan.get()));
        } finally {
            connection.stop().run();
            if (orphan.get() > 0) {
                ProcessHandle.of(orphan.get()).ifPresent(ProcessHandle::destroyForcibly);
            }
        }
    }

    @Test
    void stopKillsAProcessLeftInTheGroupOfABackgroundJobOfAnInteractiveShell() throws Exception {
        Path pidFile = directory.resolve("job-orphan.pid");
        AtomicLong orphan = new AtomicLong(-1);
        PtyConnection connection = LinuxScriptPty.start(
                "bash -ic '(nohup sleep 300 >/dev/null 2>&1 & echo $! > " + pidFile + "); sleep 300'",
                directory.toFile(), Map.of("PATH", "/usr/bin:/bin", "TERM", "xterm-256color"), 80, 24);
        try {
            await().atMost(10, TimeUnit.SECONDS)
                    .until(() -> readPid(pidFile, orphan) && !descendsFrom(connection, orphan.get()));
            connection.stop().run();
            await().atMost(5, TimeUnit.SECONDS).until(() -> !isAlive(orphan.get()));
        } finally {
            connection.stop().run();
            if (orphan.get() > 0) {
                ProcessHandle.of(orphan.get()).ifPresent(ProcessHandle::destroyForcibly);
            }
        }
    }

    private static boolean readPid(Path pidFile, AtomicLong orphan) throws IOException {
        if (!Files.exists(pidFile)) {
            return false;
        }
        String text = Files.readString(pidFile).strip();
        if (!text.matches("[0-9]{1,10}")) {
            return false;
        }
        orphan.set(Long.parseLong(text));
        return true;
    }

    private static boolean descendsFrom(PtyConnection connection, long pid) {
        return connection.process().descendants().anyMatch(handle -> handle.pid() == pid);
    }

    private static boolean isAlive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }
}
