package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Pins what the run-as launcher puts on a command line and in a child environment. The agent's own
 * variables and files are planted as canaries: none of them may ever appear in either.
 */
class RunAsLauncherTest {

    static final String CANARY_VALUE = "canary-secret-value-0123456789";

    static final Function<String, Optional<String>> HOMES = user -> Optional.of("/home/" + user);

    @TempDir
    Path stateDir;

    private static Map<String, String> agentEnvironment() {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("PATH", "/usr/local/bin:/usr/bin:/bin");
        env.put("HOME", "/home/default");
        env.put("USER", "qlawkus");
        env.put("LANG", "en_US.UTF-8");
        env.put("LC_ALL", "C.UTF-8");
        env.put("LC_CANARY", CANARY_VALUE);
        env.put("TZ", "America/Sao_Paulo");
        env.put("TERM", "xterm");
        env.put("TMPDIR", "/home/default/private-tmp");
        env.put("CANARY_SECRET", CANARY_VALUE);
        env.put("LLM_API_KEY", CANARY_VALUE);
        env.put("QUARKUS_DATASOURCE_PASSWORD", CANARY_VALUE);
        env.put("GH_TOKEN", CANARY_VALUE);
        return env;
    }

    private static RunAsLauncher launcher() {
        return new RunAsLauncher(Optional.of("agentdev"), "qlawkus", RunAsLauncher.SUDO_PATH, agentEnvironment(), HOMES);
    }

    @Test
    void commandIsSudoAsTheUserThenEnvWithAClearedEnvironmentThenTheCommand() {
        List<String> argv = launcher().command(List.of("sh", "-c", "echo hi"));

        assertEquals(List.of("/usr/bin/sudo", "-n", "-u", "agentdev", "/usr/bin/env", "-i",
                "HOME=/home/agentdev", "LANG=en_US.UTF-8", "LC_ALL=C.UTF-8",
                "PATH=/home/agentdev/.local/share/mise/shims:/home/agentdev/.local/bin:/home/agentdev/.npm-global/bin:/usr/local/bin:/usr/bin:/bin",
                "SHELL=/bin/sh", "TERM=xterm", "TMPDIR=/tmp", "TZ=America/Sao_Paulo", "USER=agentdev",
                "sh", "-c", "echo hi"), argv);
    }

    @Test
    void theAgentsOwnVariablesNeverReachTheCommandLineOrTheEnvironment() {
        RunAsLauncher launcher = launcher();
        String line = String.join("\u0000", launcher.command(List.of("sh", "-c", "env")));
        Map<String, String> environment = launcher.environment();

        for (String planted : List.of("CANARY_SECRET", "LC_CANARY", "LLM_API_KEY", "QUARKUS_DATASOURCE_PASSWORD",
                "GH_TOKEN", CANARY_VALUE, "/home/default", "private-tmp", "qlawkus")) {
            assertFalse(line.contains(planted), planted + " reached the command line: " + line);
            assertFalse(environment.containsKey(planted) || environment.containsValue(planted),
                    planted + " reached the environment: " + environment);
        }
    }

    @Test
    void theEnvironmentHoldsOnlyTheBaseNames() {
        Map<String, String> environment = launcher().environment();

        assertEquals(Set.of("HOME", "LANG", "LC_ALL", "PATH", "SHELL", "TERM", "TMPDIR", "TZ", "USER"),
                environment.keySet());
        assertEquals("/home/agentdev", environment.get("HOME"));
        assertEquals("agentdev", environment.get("USER"));
        assertEquals("/tmp", environment.get("TMPDIR"));
    }

    @Test
    void brokerClientsAndGitIdentityAreAddedWithoutPassingTheToken() {
        RunAsLauncher launcher = launcher();
        Path bin = stateDir.resolve("broker-bin");
        Path hooks = stateDir.resolve("hooks");

        Path brokerKeyFile = Path.of("/tmp/qlawkus-gh-auth-a1B2c3D4e5/key");
        launcher.enableGitHubWrapper(bin, hooks, "http://127.0.0.1:8080/internal/github", brokerKeyFile,
                Optional.of("Matheus Cruz"), Optional.of("matheus@example.test"));

        Map<String, String> environment = launcher.environment();
        assertEquals(bin + ":/home/agentdev/.local/share/mise/shims:/home/agentdev/.local/bin"
                + ":/home/agentdev/.npm-global/bin:/usr/local/bin:/usr/bin:/bin", environment.get("PATH"));
        assertEquals("http://127.0.0.1:8080/internal/github", environment.get("QLAWKUS_GITHUB_BROKER_URL"));
        assertEquals(brokerKeyFile.toString(), environment.get("QLAWKUS_GITHUB_BROKER_KEY_FILE"));
        assertEquals("1", environment.get("GIT_CONFIG_COUNT"));
        assertEquals("core.hooksPath", environment.get("GIT_CONFIG_KEY_0"));
        assertEquals(hooks.toAbsolutePath().normalize().toString(), environment.get("GIT_CONFIG_VALUE_0"));
        assertEquals("Matheus Cruz", environment.get("GIT_AUTHOR_NAME"));
        assertEquals("matheus@example.test", environment.get("GIT_COMMITTER_EMAIL"));
        assertFalse(environment.containsKey("GH_TOKEN"));

        launcher.clearGitHubWrapper();

        assertEquals("/home/agentdev/.local/share/mise/shims:/home/agentdev/.local/bin"
                + ":/home/agentdev/.npm-global/bin:/usr/local/bin:/usr/bin:/bin",
                launcher.environment().get("PATH"));
        assertFalse(launcher.environment().containsKey("QLAWKUS_GITHUB_BROKER_URL"));
        assertFalse(launcher.environment().containsKey("QLAWKUS_GITHUB_BROKER_KEY_FILE"));
        assertFalse(launcher.environment().keySet().stream().anyMatch(name -> name.startsWith("GIT_")));
    }

    @Test
    void pathFallsBackToADefaultWhenTheAgentHasNone() {
        RunAsLauncher launcher = new RunAsLauncher(Optional.of("agentdev"), "qlawkus", RunAsLauncher.SUDO_PATH,
                Map.of(), HOMES);

        assertEquals(
                "/home/agentdev/.local/share/mise/shims:/home/agentdev/.local/bin:/home/agentdev/.npm-global/bin:/usr/local/bin:/usr/bin:/bin",
                launcher.environment().get("PATH"));
        assertEquals(Set.of("HOME", "PATH", "SHELL", "TMPDIR", "USER"), launcher.environment().keySet());
    }

    @Test
    void localeAndTimezoneValuesThatCouldCarryDataAreDropped() {
        Map<String, String> agent = new LinkedHashMap<>(agentEnvironment());
        agent.put("LANG", "en_US.UTF-8 " + CANARY_VALUE);
        agent.put("TZ", "UTC;" + CANARY_VALUE);
        agent.put("PATH", "relative/bin:" + CANARY_VALUE + " x");
        RunAsLauncher launcher = new RunAsLauncher(Optional.of("agentdev"), "qlawkus", RunAsLauncher.SUDO_PATH, agent, HOMES);

        Map<String, String> environment = launcher.environment();

        assertFalse(environment.containsKey("LANG"));
        assertFalse(environment.containsKey("TZ"));
        assertEquals(
                "/home/agentdev/.local/share/mise/shims:/home/agentdev/.local/bin:/home/agentdev/.npm-global/bin:/usr/local/bin:/usr/bin:/bin",
                environment.get("PATH"));
    }

    @Test
    void aTerminalTypeIsTheOnlyPlainOverrideOfTheBase() {
        List<String> argv = launcher().command(List.of("/usr/bin/server"), Map.of("TERM", "xterm-256color"));

        assertTrue(argv.contains("TERM=xterm-256color"));
        assertFalse(argv.contains("TERM=xterm"));
        assertEquals("/usr/bin/server", argv.get(argv.size() - 1));
    }

    @Test
    void anyOtherVariableCannotRideOnTheCommandLineSoASecretNeverDoes() {
        RunAsLauncher launcher = launcher();

        assertThrows(IllegalArgumentException.class,
                () -> launcher.command(List.of("/usr/bin/server"), Map.of("API_TOKEN", "from-the-connection")));
        assertThrows(IllegalArgumentException.class,
                () -> launcher.environment(Map.of("API_TOKEN", "from-the-connection")));
    }

    @Test
    void secretVariablesNeverAppearAnywhereInTheCommandLineOrTheLauncherEnvironment() {
        RunAsLauncher launcher = launcher();
        Map<String, String> secrets = Map.of("API_TOKEN", "from-the-connection-0001", "OTHER_KEY", "second-value-0002");

        RunAsLauncher.Launch launch = launcher.launch(List.of("/usr/bin/server", "--flag"), secrets);

        String line = String.join("\u0000", launch.command());
        for (String value : secrets.values()) {
            assertFalse(line.contains(value), "a secret value reached the command line: " + line);
        }
        for (String name : secrets.keySet()) {
            assertFalse(line.contains(name), "a secret name reached the command line: " + line);
        }
        assertEquals(List.of("/usr/bin/sudo", "-n", "-u", "agentdev", "/usr/bin/env", "-i"),
                launch.command().subList(0, 6));
        assertEquals(List.of("/usr/bin/server", "--flag"),
                launch.command().subList(launch.command().size() - 2, launch.command().size()));
        assertFalse(launcher.environment().containsValue("from-the-connection-0001"));
    }

    @Test
    void secretsTravelOnStandardInputInAFixedFramingEndedByABlankLine() {
        RunAsLauncher.Launch launch = launcher().launch(List.of("/usr/bin/server"), Map.of("API_TOKEN", "ab\n"));

        assertEquals("API_TOKEN=\\0141\\0142\\0012\n\n", launch.stdin());
    }

    @Test
    void withNoSecretsTheLaunchIsThePlainCommandAndWritesNothingToStandardInput() {
        RunAsLauncher launcher = launcher();

        RunAsLauncher.Launch launch = launcher.launch(List.of("/usr/bin/server"), Map.of());

        assertEquals(launcher.command(List.of("/usr/bin/server")), launch.command());
        assertEquals("", launch.stdin());
    }

    @Test
    void secretNamesAndValuesAreValidated() {
        RunAsLauncher launcher = launcher();

        assertThrows(IllegalArgumentException.class, () -> launcher.launch(List.of("ls"), Map.of("A=B", "x")));
        assertThrows(IllegalArgumentException.class, () -> launcher.launch(List.of("ls"), Map.of("1A", "x")));
        assertThrows(IllegalArgumentException.class, () -> launcher.launch(List.of("ls"), Map.of("A", "x\u0000y")));
        assertThrows(IllegalStateException.class,
                () -> RunAsLauncher.disabled().launch(List.of("ls"), Map.of("A", "x")));
    }

    @Test
    void aDisabledLauncherLeavesTheCommandAlone() {
        RunAsLauncher disabled = RunAsLauncher.disabled();

        assertFalse(disabled.enabled());
        assertEquals(List.of("sh", "-c", "echo hi"), disabled.command(List.of("sh", "-c", "echo hi")));
    }

    @Test
    void aDisabledLauncherRefusesToBuildAnEnvironmentSoNothingIsScrubbedByAccident() {
        assertThrows(IllegalStateException.class, () -> RunAsLauncher.disabled().environment());
    }

    @Test
    void theUserMustBeAnOrdinaryAccountThatIsNotTheAgent() {
        for (String bad : List.of("root", "qlawkus", "-flag", "a b", "agent;dev", "")) {
            assertThrows(IllegalArgumentException.class,
                    () -> new RunAsLauncher(Optional.of(bad), "qlawkus", RunAsLauncher.SUDO_PATH, Map.of(), HOMES),
                    "'" + bad + "' must be refused");
        }
    }

    @Test
    void anUnknownUserHasNoHomeAndTheCommandIsRefusedNeverRunAsTheAgent() {
        RunAsLauncher launcher = new RunAsLauncher(Optional.of("agentdev"), "qlawkus", RunAsLauncher.SUDO_PATH,
                agentEnvironment(), user -> Optional.empty());

        assertThrows(RunAsLauncher.LauncherException.class, () -> launcher.command(List.of("sh", "-c", "id")));
    }

    @Test
    void aCommandThatWouldBeReadAsAnAssignmentOrAnOptionIsRefused() {
        RunAsLauncher launcher = launcher();

        assertThrows(IllegalArgumentException.class, () -> launcher.command(List.of("LD_PRELOAD=/x.so", "ls")));
        assertThrows(IllegalArgumentException.class, () -> launcher.command(List.of("-S", "ls")));
        assertThrows(IllegalArgumentException.class, () -> launcher.command(List.of()));
    }

    @Test
    void theStateDirectoryAndItsCanaryNeverAppearInTheLauncherOutput() throws Exception {
        Path canary = Files.writeString(stateDir.resolve("secrets.p12"), CANARY_VALUE);
        RunAsLauncher launcher = launcher();

        String everything = launcher.command(List.of("cat", "x")) + " " + launcher.environment();

        assertFalse(everything.contains(stateDir.toString()));
        assertFalse(everything.contains(canary.getFileName().toString()));
        assertFalse(everything.contains(CANARY_VALUE));
    }

    @Test
    void shellLineQuotesEveryArgumentForAPosixShell() {
        String line = launcher().shellLine(List.of("/usr/bin/sudo", "it's", "$(id)", "a b"));

        assertEquals("'/usr/bin/sudo' 'it'\\''s' '$(id)' 'a b'", line);
    }

    @Test
    void aFailureOfSudoItselfIsRecognisedFromItsMessage() {
        RunAsLauncher launcher = launcher();

        assertTrue(launcher.launcherFailure(1, "sudo: a password is required\n").isPresent());
        assertTrue(launcher.launcherFailure(1, "sudo: sorry, user qlawkus is not allowed to execute 'x'").isPresent());
        assertTrue(launcher.launcherFailure(1, "sudo: unknown user agentdev\n").isPresent());
        assertFalse(launcher.launcherFailure(0, "").isPresent());
        assertFalse(launcher.launcherFailure(1, "grep: no match\n").isPresent());
        assertFalse(RunAsLauncher.disabled().launcherFailure(1, "sudo: a password is required").isPresent());
    }

    @Test
    void pathResolvesUserBinDirectoriesFromEachPrincipalsHomeWithoutHardcodingAgentdev() {
        Function<String, Optional<String>> customHomes = user -> switch (user) {
            case "alice" -> Optional.of("/srv/sandboxes/alice");
            case "bob" -> Optional.of("/var/homes/bob/");
            default -> Optional.empty();
        };
        RunAsLauncher alice = new RunAsLauncher(Optional.of("alice"), "qlawkus", RunAsLauncher.SUDO_PATH,
                Map.of("PATH", "/usr/local/bin:/usr/bin"), customHomes);
        RunAsLauncher bob = new RunAsLauncher(Optional.of("bob"), "qlawkus", RunAsLauncher.SUDO_PATH,
                Map.of("PATH", "/var/homes/bob/.local/bin:/usr/bin"), customHomes);

        assertEquals(
                "/srv/sandboxes/alice/.local/share/mise/shims:/srv/sandboxes/alice/.local/bin:/srv/sandboxes/alice/.npm-global/bin:/usr/local/bin:/usr/bin",
                alice.path());
        assertFalse(alice.path().contains("agentdev"), alice.path());
        assertEquals(
                "/var/homes/bob/.local/share/mise/shims:/var/homes/bob/.local/bin:/var/homes/bob/.npm-global/bin:/usr/bin",
                bob.path());
    }

    @Test
    void explicitPrincipalOverloadsResolveHomeAndPathPerPrincipalAndRefusePrivilegedAccounts() {
        Function<String, Optional<String>> customHomes = user -> Optional.of("/srv/users/" + user);
        RunAsLauncher launcher = new RunAsLauncher(Optional.of("agentdev"), "qlawkus", RunAsLauncher.SUDO_PATH,
                Map.of("PATH", "/usr/bin:/bin"), customHomes);

        Map<String, String> carolEnv = launcher.environment("carol", Map.of());
        List<String> carolCmd = launcher.command("carol", List.of("id"), Map.of());

        assertEquals("/srv/users/carol", carolEnv.get("HOME"));
        assertEquals("carol", carolEnv.get("USER"));
        assertEquals(
                "/srv/users/carol/.local/share/mise/shims:/srv/users/carol/.local/bin:/srv/users/carol/.npm-global/bin:/usr/bin:/bin",
                carolEnv.get("PATH"));
        assertTrue(carolCmd.contains("-u") && carolCmd.contains("carol"), carolCmd.toString());
        assertThrows(IllegalArgumentException.class, () -> launcher.path("root"));
        assertThrows(IllegalArgumentException.class, () -> launcher.environment("qlawkus", Map.of()));
    }

    @Test
    void gitTrustsTheWorkspaceOnTopOfTheGitHubHooks() {
        RunAsLauncher launcher = RunAsShellFixture.launcher(Path.of("/usr/bin/sudo"), "/usr/bin:/bin");
        launcher.trustWorkspace(Path.of("/home/default/workspace"));
        launcher.enableGitHubWrapper(Path.of("/tmp/bin"), Path.of("/tmp/hooks"),
                "http://127.0.0.1:8080/internal/github",
                Path.of("/tmp/qlawkus-gh-auth-a1B2c3D4e5/key"), Optional.empty(),
                Optional.empty());

        Map<String, String> environment = launcher.environment();

        assertEquals("3", environment.get("GIT_CONFIG_COUNT"));
        assertEquals(List.of("safe.directory=/home/default/workspace", "safe.directory=/home/default/workspace/*",
                "core.hooksPath=/tmp/hooks"),
                IntStream.range(0, 3)
                        .mapToObj(i -> environment.get("GIT_CONFIG_KEY_" + i) + "=" + environment.get("GIT_CONFIG_VALUE_" + i))
                        .toList());
    }

    @Test
    void aCommandWaitsForEveryPreparationAndOneThatFailedStillCounts() throws InterruptedException {
        RunAsLauncher launcher = launcher();
        CountDownLatch second = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        launcher.prepareInBackground(() -> {
            try {
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("the first one failed");
        });
        launcher.prepareInBackground(second::countDown);
        assertTrue(second.await(10, TimeUnit.SECONDS));

        CompletableFuture<List<String>> command = CompletableFuture.supplyAsync(() -> launcher.command(List.of("true")));
        assertThrows(TimeoutException.class, () -> command.get(200, TimeUnit.MILLISECONDS));
        release.countDown();

        ExecutionException refused = assertThrows(ExecutionException.class, () -> command.get(10, TimeUnit.SECONDS));
        assertTrue(refused.getCause().getMessage().contains("the first one failed"), refused.getMessage());
    }

    @Test
    void aSudoWarningDoesNotHideTheRunAsGroup(@TempDir Path directory) throws IOException {
        RunAsLauncher launcher = RunAsShellFixture.launcher(FakeSudo.warning(directory), "/usr/bin:/bin");

        OptionalInt group = launcher.groupId();

        assertEquals(OptionalInt.of((int) Files.getAttribute(directory, "unix:gid")), group);
    }

    @Test
    void aGroupIdAboveTheSignedRangeIsStillRead(@TempDir Path directory) throws IOException {
        RunAsLauncher launcher = RunAsShellFixture.launcher(FakeSudo.answering(directory, "3000000000"),
                "/usr/bin:/bin");

        OptionalInt group = launcher.groupId();

        assertEquals(OptionalInt.of((int) 3_000_000_000L), group);
    }
}
