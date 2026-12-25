package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RunAsGitHubCredentialsTest {

    // thrillhousebot:allow-secret a fake token that only exists in this test, never a real credential
    private static final String TOKEN = "ghp_private-token-for-test-1234567890";

    @TempDir
    Path directory;

    @Test
    void removesLegacyCredentialsAndKeepsTheTokenOutOfTheRunAsHome() throws Exception {
        Path home = Files.createDirectories(directory.resolve("agentdev-home"));
        Path ghConfig = Files.createDirectories(home.resolve(".config/gh"));
        Files.writeString(ghConfig.resolve("hosts.yml"), "oauth_token: " + TOKEN);
        Files.writeString(home.resolve(".git-credentials"), "https://user:" + TOKEN + "@github.com\n");
        Path bin = Files.createDirectories(directory.resolve("bin"));
        Path sudoLog = directory.resolve("sudo.log");
        Path sudo = FakeSudo.working(bin, sudoLog);
        RunAsLauncher runAs = new RunAsLauncher(Optional.of("agentdev"), "qlawkus", sudo.toString(),
                Map.of("PATH", bin + ":/usr/bin:/bin"), ignored -> Optional.of(home.toString()));
        ChildEnvironment childEnvironment = mock(ChildEnvironment.class);
        when(childEnvironment.configuredSecrets()).thenReturn(Map.of(ChildEnvironment.GH_TOKEN, TOKEN));
        GitHubCommandBroker broker = mock(GitHubCommandBroker.class);
        when(broker.configure()).thenReturn(Optional.empty());

        RunAsGitHubCredentials credentials = new RunAsGitHubCredentials(runAs, childEnvironment, broker);

        assertTrue(credentials.reconcile().isEmpty());

        assertFalse(Files.exists(ghConfig.resolve("hosts.yml")));
        assertFalse(Files.exists(home.resolve(".git-credentials")));
        List<String> invocations = FakeSudo.invocations(sudoLog);
        assertFalse(String.join("\n", invocations).contains(TOKEN));
        assertFalse(runAs.environment().containsKey(ChildEnvironment.GH_TOKEN));
        assertTrue(invocations.get(0).contains("/bin/sh -c"), invocations.toString());
        verify(broker).configure();
        assertFalse(Files.exists(home.resolve(".config/qlawkus")));
        assertFalse(Files.exists(home.resolve(".local/bin/gh")));
    }

    @Test
    void ghPullRequestWrapperAddsTheSignatureAndDoesNotDuplicateIt() throws Exception {
        Path bin = Files.createDirectories(directory.resolve("bin"));
        Path calls = directory.resolve("gh-calls.log");
        Path gh = executable(bin.resolve("gh"), "#!/bin/sh\n"
                + "state='" + directory.resolve("pr-body") + "'\n"
                + "case \"$1 $2\" in\n"
                + "  'pr create') printf '%s\\n' 'https://github.com/owner/project/pull/42' ;;\n"
                + "  'pr view') if [ -f \"$state\" ]; then cat \"$state\"; else printf '%s' 'A useful description'; fi ;;\n"
                + "  'pr edit') printf '%s' \"$5\" > \"$state\"; printf '%s\\n' \"$*\" >> '" + calls + "';;\n"
                + "esac\n");
        Path wrapper = executable(directory.resolve("gh-wrapper"), GitHubAttribution.ghWrapper(gh.toString()));

        Process process = new ProcessBuilder(wrapper.toString(), "pr", "create", "--title", "Example")
                .redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());

        assertEquals(0, process.waitFor(), output);
        assertTrue(output.contains("https://github.com/owner/project/pull/42"), output);
        Process repeated = new ProcessBuilder(wrapper.toString(), "pr", "create", "--title", "Example")
                .redirectErrorStream(true).start();
        assertEquals(0, repeated.waitFor());
        String edits = Files.readString(calls);
        assertTrue(edits.contains(GitHubAttribution.SIGNATURE), edits);
        assertTrue(edits.contains("A useful description"), edits);
        assertEquals(1, edits.split("pr edit", -1).length - 1, edits);
    }

    @Test
    void tokenCannotBeConfiguredWithoutRunAs() {
        ChildEnvironment childEnvironment = mock(ChildEnvironment.class);
        when(childEnvironment.configuredSecrets()).thenReturn(Map.of(ChildEnvironment.GH_TOKEN, TOKEN));
        GitHubCommandBroker broker = mock(GitHubCommandBroker.class);

        RunAsGitHubCredentials credentials = new RunAsGitHubCredentials(
                RunAsLauncher.disabled(), childEnvironment, broker);

        assertTrue(credentials.reconcile().orElseThrow().contains("run-as"));
        verify(broker, never()).configure();
    }

    @Test
    void brokenLauncherWithoutTokenLeavesBootRunning() {
        Path bin = directory.resolve("bin");
        RunAsLauncher runAs = new RunAsLauncher(Optional.of("agentdev"), "qlawkus",
                bin.resolve("missing-sudo").toString(), Map.of(), ignored -> Optional.of(directory.toString()));
        ChildEnvironment childEnvironment = mock(ChildEnvironment.class);
        when(childEnvironment.configuredSecrets()).thenReturn(Map.of());
        GitHubCommandBroker broker = mock(GitHubCommandBroker.class);

        RunAsGitHubCredentials credentials = new RunAsGitHubCredentials(runAs, childEnvironment, broker);

        assertTrue(credentials.reconcile("sudo: effective uid is not 0").isEmpty());
        verify(broker, never()).configure();
    }

    @Test
    void brokenLauncherWithTokenFailsNamingTheLauncher() {
        Path bin = directory.resolve("bin");
        RunAsLauncher runAs = new RunAsLauncher(Optional.of("agentdev"), "qlawkus",
                bin.resolve("missing-sudo").toString(), Map.of(), ignored -> Optional.of(directory.toString()));
        ChildEnvironment childEnvironment = mock(ChildEnvironment.class);
        when(childEnvironment.configuredSecrets()).thenReturn(Map.of(ChildEnvironment.GH_TOKEN, TOKEN));
        GitHubCommandBroker broker = mock(GitHubCommandBroker.class);

        RunAsGitHubCredentials credentials = new RunAsGitHubCredentials(runAs, childEnvironment, broker);

        String failure = credentials.reconcile("sudo: effective uid is not 0").orElseThrow();
        assertTrue(failure.contains("effective uid is not 0"), failure);
        assertFalse(failure.contains("former GitHub CLI login"), failure);
        verify(broker, never()).configure();
    }

    private static Path executable(Path path, String contents) throws Exception {
        Files.writeString(path, contents);
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwx------"));
        return path;
    }
}
