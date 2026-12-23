package dev.omatheusmesmo.qlawkus.tool.shell;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the launcher against a fake {@code sudo}: the process tree it builds and the way it ends one
 * whose members the agent's user could not signal itself.
 */
@DisabledOnOs(OS.WINDOWS)
class RunAsLauncherProcessTest {

    @TempDir
    Path directory;

    private RunAsLauncher launcher(Path sudo) {
        return new RunAsLauncher(Optional.of("agentdev"), "qlawkus", sudo.toString(), Map.of("PATH", "/usr/bin:/bin"),
                user -> Optional.of("/home/" + user));
    }

    @Test
    void stoppingATreeKillsItsMembersThroughTheLauncherAndEndsTheLauncherProcess() throws Exception {
        Path log = directory.resolve("sudo.log");
        RunAsLauncher launcher = launcher(FakeSudo.working(directory, log));
        List<String> argv = launcher.command(List.of("sh", "-c", "sleep 300 & echo $! ; wait"));
        Process process = new ProcessBuilder(argv).redirectErrorStream(true).start();
        BufferedReader output = new BufferedReader(new InputStreamReader(process.getInputStream()));
        long grandchild = Long.parseLong(output.readLine().trim());
        assertTrue(ProcessHandle.of(grandchild).orElseThrow().isAlive());

        launcher.destroyTree(process);

        await().atMost(10, TimeUnit.SECONDS).until(() -> !process.isAlive());
        await().atMost(10, TimeUnit.SECONDS).until(() -> ProcessHandle.of(grandchild).map(h -> !h.isAlive()).orElse(true));
        List<String> invocations = FakeSudo.invocations(log);
        assertEquals(2, invocations.size(), "the command and one kill through the launcher: " + invocations);
        String kill = invocations.get(1);
        assertTrue(kill.startsWith("-n -u agentdev /usr/bin/env -i "), kill);
        assertTrue(kill.contains("/bin/sh -c kill -KILL -- \"$@\" sh "), "the pids are arguments, "
                + "never text interpolated into the shell command: " + kill);
        assertTrue(kill.contains(Long.toString(grandchild)), "the grandchild pid must be named: " + kill);
    }

    @Test
    void aMemberThatOutlivesItsKillIsNeverSignalledAgain() throws Exception {
        Path log = directory.resolve("sudo.log");
        RunAsLauncher launcher = launcher(FakeSudo.ignoringKills(directory, log));
        List<String> argv = launcher.command(List.of("sh", "-c", "sleep 300 & echo $! ; wait"));
        Process process = new ProcessBuilder(argv).redirectErrorStream(true).start();
        BufferedReader output = new BufferedReader(new InputStreamReader(process.getInputStream()));
        long grandchild = Long.parseLong(output.readLine().trim());

        launcher.destroyTree(process);

        await().atMost(10, TimeUnit.SECONDS).until(() -> !process.isAlive());
        await().atMost(10, TimeUnit.SECONDS).until(() -> ProcessHandle.of(grandchild).map(h -> !h.isAlive()).orElse(true));
        long kills = FakeSudo.invocations(log).stream().filter(line -> line.contains("kill -KILL")).count();
        assertEquals(1, kills, "a member still alive after its kill, such as an unreaped zombie, is not signalled again");
    }

    @Test
    void stoppingATreeNeverKillsAProcessThatIsNotInIt() throws Exception {
        Path log = directory.resolve("sudo.log");
        RunAsLauncher launcher = launcher(FakeSudo.working(directory, log));
        Process bystander = new ProcessBuilder("sleep", "300").start();
        try {
            Process process = new ProcessBuilder(launcher.command(List.of("sh", "-c", "sleep 300 & wait"))).start();

            launcher.destroyTree(process);

            await().atMost(10, TimeUnit.SECONDS).until(() -> !process.isAlive());
            assertTrue(bystander.isAlive(), "a sibling process must survive");
            assertFalse(String.join("\n", FakeSudo.invocations(log)).contains(Long.toString(bystander.pid())));
        } finally {
            bystander.destroyForcibly();
        }
    }

    @Test
    void whenTheLauncherCannotKillTheProcessItStillEndsTheLauncherProcessWithoutRunningAnythingAsTheAgent()
            throws Exception {
        Path log = directory.resolve("refusing.log");
        RunAsLauncher launcher = launcher(FakeSudo.refusing(directory, log, "sudo: a password is required"));
        Process process = new ProcessBuilder("sleep", "300").start();

        launcher.destroyTree(process);

        await().atMost(10, TimeUnit.SECONDS).until(() -> !process.isAlive());
        assertTrue(FakeSudo.invocations(log).isEmpty() || FakeSudo.invocations(log).stream()
                .allMatch(line -> line.startsWith("-n -u agentdev ")), FakeSudo.invocations(log).toString());
    }

    @Test
    void theProbeReportsAWorkingLauncherAndNamesAFailingOne() throws Exception {
        Path log = directory.resolve("probe.log");

        assertTrue(launcher(FakeSudo.working(directory, log)).startup(":", directory).problem().isEmpty());
        Optional<String> failure = launcher(FakeSudo.refusing(directory, log, "sudo: a password is required")).startup(":", directory).problem();

        assertTrue(failure.isPresent());
        assertTrue(failure.get().contains("a password is required"), failure.get());
    }

    @Test
    void aMissingSudoBinaryFailsTheProbe() {
        Optional<String> failure = launcher(directory.resolve("no-such-sudo")).startup(":", directory).problem();

        assertTrue(failure.isPresent());
    }

    static final String TRICKY = "p@ss w0rd 'q' \"d\" $(touch pwned) `id` back\\slash \\n \\0101 \u00fcn\u00ef\u20ac\n\nend\n\n";

    static final String PLAIN = "plain-secret-value-0002";

    private Process startWithSecrets(RunAsLauncher launcher, String script, Map<String, String> secrets) throws Exception {
        RunAsLauncher.Launch launch = launcher.launch(List.of("/bin/sh", "-c", script), secrets);
        Process process = new ProcessBuilder(launch.command()).directory(directory.toFile()).start();
        launch.feed(process);
        return process;
    }

    @Test
    void secretsReachTheChildOverStandardInputAndNeverTheCommandLineOfAnyProcessTheLauncherStarts() throws Exception {
        Path log = directory.resolve("sudo.log");
        RunAsLauncher launcher = launcher(FakeSudo.working(directory, log));
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("API_TOKEN", TRICKY);
        secrets.put("OTHER_KEY", PLAIN);

        Process process = startWithSecrets(launcher,
                "printf %s \"$API_TOKEN\" > first; printf %s \"$OTHER_KEY\" > second; "
                        + "tr -d '\\0' < /proc/$$/cmdline > cmdline; cat",
                secrets);
        try (OutputStream stdin = process.getOutputStream()) {
            stdin.write("protocol-line-one\nprotocol-line-two\n".getBytes(StandardCharsets.UTF_8));
        }
        String forwarded = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        assertEquals(0, process.exitValue());
        assertEquals("protocol-line-one\nprotocol-line-two\n", forwarded,
                "the child must see the rest of standard input untouched");
        assertEquals(TRICKY, Files.readString(directory.resolve("first")));
        assertEquals(PLAIN, Files.readString(directory.resolve("second")));
        String recorded = String.join("\n", FakeSudo.invocations(log));
        assertFalse(recorded.contains(PLAIN), recorded);
        assertFalse(recorded.contains("p@ss"), recorded);
        assertFalse(Files.readString(directory.resolve("cmdline")).contains(PLAIN));
        assertFalse(Files.exists(directory.resolve("pwned")), "a value must never be executed");
    }

    @Test
    void aChildWhoseStandardInputEndsBeforeTheFramingIsCompleteDoesNotRun() throws Exception {
        RunAsLauncher launcher = launcher(FakeSudo.working(directory, directory.resolve("sudo.log")));
        RunAsLauncher.Launch launch = launcher.launch(List.of("/bin/sh", "-c", "touch ran"), Map.of("API_TOKEN", PLAIN));
        Process process = new ProcessBuilder(launch.command()).directory(directory.toFile()).start();
        byte[] truncated = new String(launch.stdin(), StandardCharsets.UTF_8).stripTrailing()
                .getBytes(StandardCharsets.UTF_8);
        try (OutputStream stdin = process.getOutputStream()) {
            stdin.write(truncated);
        }

        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        assertTrue(process.exitValue() != 0);
        assertFalse(Files.exists(directory.resolve("ran")));
    }

    @Test
    void commandArgumentsAreNeverParsedByTheShellPreludeNorByEnv() throws Exception {
        RunAsLauncher launcher = launcher(FakeSudo.working(directory, directory.resolve("sudo.log")));
        String hostile = "$(touch pwned); `touch pwned`; 'x' \"y\" ; touch pwned #";
        RunAsLauncher.Launch launch = launcher.launch(List.of("/usr/bin/printf", "%s", hostile),
                Map.of("API_TOKEN", PLAIN));
        Process process = new ProcessBuilder(launch.command()).directory(directory.toFile()).start();
        launch.feed(process);
        process.getOutputStream().close();

        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        assertEquals(hostile, output);
        assertFalse(Files.exists(directory.resolve("pwned")));
    }
}
