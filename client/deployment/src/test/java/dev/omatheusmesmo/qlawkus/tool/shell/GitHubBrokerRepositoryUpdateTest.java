package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

class GitHubBrokerRepositoryUpdateTest {

    private static final String GITHUB_URL = "https://github.com/owner/sample.git";

    /** Git starts it on its own after a fetch or a commit, and it would write while the directory is being deleted. */
    private static final Map<String, String> NO_BACKGROUND_MAINTENANCE = Map.of("GIT_CONFIG_COUNT", "1",
            "GIT_CONFIG_KEY_0", "maintenance.auto", "GIT_CONFIG_VALUE_0", "false");

    @TempDir
    Path directory;

    private Path upstream;
    private Path workspace;
    private HttpServer server;
    private volatile int lastResponseCharacters;
    private final List<Path> wrappers = new ArrayList<>();

    @BeforeEach
    void startBrokerAgainstALocalUpstream() throws Exception {
        upstream = Files.createDirectories(directory.resolve("upstream"));
        git(upstream, "init", "-b", "main", ".");
        commit(upstream, "first");
        commit(upstream, "second");
        workspace = Files.createDirectories(directory.resolve("workspace")).toRealPath();

        ChildEnvironment childEnvironment = mock(ChildEnvironment.class);
        SecretRedactor redactor = mock(SecretRedactor.class);
        WorkspaceConfinement confinement = new WorkspaceConfinement(null, RunAsLauncher.disabled());
        when(childEnvironment.configuredSecrets()).thenReturn(Map.of("GH_TOKEN", "unit-test-token"));
        when(redactor.redact(any())).thenAnswer(call -> call.getArgument(0));
        GitHubCommandBroker broker = new GitHubCommandBroker(childEnvironment, null, null,
                RunAsShellFixture.launcher(Path.of("/bin/false"), "/usr/bin:/bin"), null, confinement, redactor);
        confinement.workspaceRoot = workspace.toString();
        confinement.restrictToWorkspace = true;
        broker.privateConfigDirectory = Files.createDirectories(directory.resolve("private"));
        broker.brokerCapability = "a".repeat(43);
        broker.ghExecutable = script("fake-gh", "#!/bin/sh\necho 1\n").toString();
        broker.gitExecutable = script("git-to-upstream", "#!/bin/sh\nexec /usr/bin/git -c maintenance.auto=false -c 'url."
                + upstream.toUri() + ".insteadOf=" + GITHUB_URL + "' \"$@\"\n").toString();

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/github/git", exchange -> {
            GitHubCommandBroker.CommandResult result = broker.git(exchange.getRequestBody().readAllBytes());
            lastResponseCharacters = result.stdout().length();
            respond(exchange, result);
        });
        server.start();
        Files.writeString(directory.resolve("broker-key"), "a".repeat(43));

        Path helper = script("git-bundle-client", GitHubCommandBroker.gitBundleClientScript());
        wrappers.add(script("git-inline", GitHubCommandBroker.clientScript("git")));
        wrappers.add(script("git-run-as", GitHubCommandBroker.clientScript("git", "exec /usr/bin/git \"$@\"",
                GitHubCommandBroker.bundleFallbackLine("'" + System.getProperty("user.name") + "'",
                        "'" + helper + "'", "/bin/false"))));
        wrappers.add(script("git-run-as-other-user", GitHubCommandBroker.clientScript("git",
                "exec /usr/bin/git \"$@\"",
                GitHubCommandBroker.bundleFallbackLine("'another-user'", "/bin/false", "'" + helper + "'"))));
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void pullCatchesUpARepositoryThatFellSeveralCommitsBehind() throws Exception {
        List<Path> repositories = new ArrayList<>();
        for (int i = 0; i < wrappers.size(); i++) {
            repositories.add(cloneUpstream("full-" + i));
            repositories.add(cloneUpstream("shallow-" + i, "--depth=1"));
        }
        commit(upstream, "third");
        commit(upstream, "fourth");
        commit(upstream, "fifth");
        git(upstream, "tag", "-a", "v1", "-m", "v1");

        for (int i = 0; i < repositories.size(); i++) {
            Path repository = repositories.get(i);

            broker(wrappers.get(i / 2), repository, "pull");

            assertEquals(git(upstream, "rev-parse", "HEAD"), git(repository, "rev-parse", "HEAD"),
                    repository.toString());

            broker(wrappers.get(i / 2), repository, "pull");
        }
    }

    @Test
    void fetchUpdatesRemoteBranchesWithoutPublishingLocalOnes() throws Exception {
        for (int i = 0; i < wrappers.size(); i++) {
            Path wrapper = wrappers.get(i);
            Path repository = cloneUpstream("fetch-" + i);
            Path shallow = cloneUpstream("fetch-shallow-" + i, "--depth=1");
            git(repository, "branch", "local-only");
            commit(upstream, "ahead " + i);
            commit(upstream, "further ahead " + i);

            broker(wrapper, repository, "fetch", "origin");

            assertEquals(git(upstream, "rev-parse", "main"), git(repository, "rev-parse", "origin/main"));
            assertEquals("", git(repository, "branch", "-r", "--list", "origin/local-only"));

            broker(wrapper, repository, "fetch", "origin");
            broker(wrapper, shallow, "fetch", "origin");

            assertEquals(git(upstream, "rev-parse", "main"), git(shallow, "rev-parse", "origin/main"));

            git(upstream, "branch", "old-" + i, "main~2");
            broker(wrapper, repository, "fetch", "origin");

            assertEquals(git(upstream, "rev-parse", "old-" + i), git(repository, "rev-parse", "origin/old-" + i));

            git(upstream, "tag", "-a", "late-" + i, "-m", "late", "main~1");
            broker(wrapper, repository, "fetch", "origin");

            assertEquals(git(upstream, "rev-parse", "late-" + i), git(repository, "rev-parse", "late-" + i));
        }
    }

    @Test
    void fetchingANamedBranchUpdatesItsRemoteBranch() throws Exception {
        List<List<String>> forms = List.of(List.of("fetch", "origin", "main"),
                List.of("fetch", "origin", "main:refs/remotes/origin/main"));
        for (int i = 0; i < forms.size(); i++) {
            Path repository = cloneUpstream("named-" + i);
            commit(upstream, "named " + i);
            commit(upstream, "named again " + i);

            broker(wrappers.get(0), repository, forms.get(i).toArray(String[]::new));

            assertEquals(git(upstream, "rev-parse", "main"), git(repository, "rev-parse", "origin/main"),
                    forms.get(i).toString());
        }
    }

    @Test
    void fetchReturnsOnlyWhatTheRepositoryIsMissing() throws Exception {
        byte[] history = new byte[256 * 1024];
        new Random(1).nextBytes(history);
        Files.write(upstream.resolve("large"), history);
        commit(upstream, "large history");
        Path repository = cloneUpstream("incremental");
        commit(upstream, "small change");

        broker(wrappers.get(0), repository, "fetch", "origin");

        assertTrue(lastResponseCharacters < 16 * 1024, "bundle characters: " + lastResponseCharacters);
    }

    @Test
    void lsRemoteKeepsItsOptions() throws Exception {
        git(upstream, "tag", "v1");
        Path repository = cloneUpstream("listing");

        String listed = broker(wrappers.get(0), repository, "ls-remote", "--heads", "origin");

        assertEquals(git(upstream, "rev-parse", "main") + "\trefs/heads/main", listed);
    }

    private Path cloneUpstream(String name, String... options) throws Exception {
        List<String> arguments = new ArrayList<>(List.of("clone"));
        arguments.addAll(List.of(options));
        arguments.add(upstream.toUri().toString());
        arguments.add(name);
        git(workspace, arguments.toArray(String[]::new));
        Path repository = workspace.resolve(name);
        git(repository, "remote", "set-url", "origin", GITHUB_URL);
        return repository;
    }

    private String broker(Path wrapper, Path repository, String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of(wrapper.toString()));
        command.addAll(List.of(arguments));
        return run(repository, command, Map.of(
                "QLAWKUS_GITHUB_BROKER_URL", "http://127.0.0.1:" + server.getAddress().getPort() + "/internal/github",
                "QLAWKUS_GITHUB_BROKER_KEY_FILE", directory.resolve("broker-key").toString()));
    }

    private static void commit(Path repository, String message) throws Exception {
        Files.writeString(repository.resolve(message.replace(' ', '-')), message);
        git(repository, "add", "-A");
        git(repository, "commit", "-m", message);
    }

    private static String git(Path repository, String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of("/usr/bin/git"));
        command.addAll(List.of(arguments));
        return run(repository, command, Map.of());
    }

    private static String run(Path directory, List<String> command, Map<String, String> environment) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true);
        builder.environment().putAll(environment);
        builder.environment().put("GIT_CONFIG_GLOBAL", "/dev/null");
        builder.environment().put("GIT_CONFIG_NOSYSTEM", "1");
        builder.environment().putAll(NO_BACKGROUND_MAINTENANCE);
        builder.environment().put("GIT_AUTHOR_NAME", "Qlawkus Test");
        builder.environment().put("GIT_AUTHOR_EMAIL", "test@example.test");
        builder.environment().put("GIT_COMMITTER_NAME", "Qlawkus Test");
        builder.environment().put("GIT_COMMITTER_EMAIL", "test@example.test");
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        assertEquals(0, process.waitFor(), String.join(" ", command) + "\n" + output);
        return output;
    }

    private Path script(String name, String content) throws IOException {
        Path script = Files.writeString(directory.resolve(name), content);
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        return script;
    }

    private static void respond(HttpExchange exchange, GitHubCommandBroker.CommandResult result) throws IOException {
        byte[] body = (result.rejected() ? result.stderr() : result.stdout()).getBytes(StandardCharsets.UTF_8);
        if (!result.rejected()) {
            exchange.getResponseHeaders().add("X-Qlawkus-Exit-Code", Integer.toString(result.exitCode()));
            exchange.getResponseHeaders().add("X-Qlawkus-Stderr", Base64.getEncoder()
                    .encodeToString(result.stderr().getBytes(StandardCharsets.UTF_8)));
            if (result.gitBundle()) {
                exchange.getResponseHeaders().add("X-Qlawkus-Git-Bundle", "true");
            }
        }
        exchange.sendResponseHeaders(result.rejected() ? 400 : 200, body.length == 0 ? -1 : body.length);
        try (var output = exchange.getResponseBody()) {
            output.write(body);
        }
    }
}
