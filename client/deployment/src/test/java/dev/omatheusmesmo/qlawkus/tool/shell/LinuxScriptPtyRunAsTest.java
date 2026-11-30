package dev.omatheusmesmo.qlawkus.tool.shell;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The native pseudo terminal path (util-linux {@code script}) starts the terminal's program through the
 * launcher when run-as is enabled, and never as the agent when the launcher is missing.
 */
@EnabledIf("scriptIsInstalled")
class LinuxScriptPtyRunAsTest {

    static boolean scriptIsInstalled() {
        return "Linux".equals(System.getProperty("os.name")) && Files.isExecutable(Path.of("/usr/bin/script"))
                && Files.isExecutable(Path.of("/usr/bin/stty")) && Files.isExecutable(Path.of("/usr/bin/tty"));
    }

    @TempDir
    Path directory;

    @Test
    void theTerminalProgramRunsThroughTheLauncher() throws Exception {
        Path log = directory.resolve("sudo.log");
        RunAsLauncher launcher = RunAsShellFixture.launcher(FakeSudo.working(directory, log), "/usr/bin:/bin");

        PtyConnection connection = LinuxScriptPty.start("echo native-routed", directory.toFile(),
                launcher.environment(Map.of("TERM", "xterm-256color")), 80, 24, launcher);
        try {
            StringBuilder seen = new StringBuilder();
            BufferedReader output = connection.output();
            await().atMost(10, TimeUnit.SECONDS).until(() -> {
                while (output.ready()) {
                    seen.append((char) output.read());
                }
                return seen.toString().contains("native-routed");
            });
        } finally {
            connection.stop().run();
        }

        List<String> invocations = FakeSudo.invocations(log);
        assertEquals(1, invocations.size(), invocations.toString());
        assertTrue(invocations.get(0).startsWith("-n -u agentdev /usr/bin/env -i HOME=/home/agentdev "), invocations.get(0));
        assertTrue(invocations.get(0).endsWith(" /bin/sh -c echo native-routed"), invocations.get(0));
    }

    @Test
    void aMissingLauncherNeverRunsTheProgramAsTheAgent() throws Exception {
        Path marker = directory.resolve("ran-as-the-agent");
        RunAsLauncher launcher = RunAsShellFixture.launcher(directory.resolve("no-such-sudo"), "/usr/bin:/bin");

        try {
            PtyConnection connection = LinuxScriptPty.start("touch '" + marker + "'", directory.toFile(),
                    launcher.environment(Map.of("TERM", "xterm-256color")), 80, 24, launcher);
            Thread.sleep(1000);
            connection.stop().run();
        } catch (IOException refused) {
            assertFalse(refused.getMessage().isBlank());
        }

        assertFalse(Files.exists(marker));
    }
}
