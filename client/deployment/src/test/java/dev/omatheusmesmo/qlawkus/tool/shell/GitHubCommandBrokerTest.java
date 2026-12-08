package dev.omatheusmesmo.qlawkus.tool.shell;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitHubCommandBrokerTest {

    @TempDir
    Path directory;

    @Test
    void onlyHttpsGithubRemotesAreAccepted() {
        assertTrue(GitHubCommandBroker.isGitHubUrl("https://github.com/owner/repo"));
        assertTrue(GitHubCommandBroker.isGitHubUrl("https://github.com/owner/repo.git"));
        for (String remote : List.of("http://github.com/owner/repo", "https://github.com.evil/owner/repo",
                "https://user@github.com/owner/repo", "https://github.com/owner/repo?token=x",
                "ssh://git@github.com/owner/repo.git", "https://github.com/owner/repo/tree/main")) {
            assertTrue(!GitHubCommandBroker.isGitHubUrl(remote), remote);
        }
    }

    @Test
    void credentialAndConfigurationCommandsAreBlocked() {
        for (List<String> args : List.of(List.of("auth", "token"), List.of("auth", "login"),
                List.of("config", "set", "editor", "sh"), List.of("alias", "set", "x", "y"),
                List.of("extension", "install", "owner/repo"),
                List.of("codespace", "ssh", "--", "-o", "ProxyCommand=sh"),
                List.of("api", "--hostname", "evil.test", "/user"),
                List.of("-R", "owner/repo", "auth", "token"), List.of("--hostname", "evil.test", "auth", "token"))) {
            assertThrows(IllegalArgumentException.class, () -> GitHubCommandBroker.validateGh(args), args.toString());
        }
        GitHubCommandBroker.validateGh(List.of("auth", "status"));
        for (List<String> args : List.of(
                List.of("issue", "list", "--limit", "50"),
                List.of("pr", "view", "--json", "title,body"),
                List.of("repo", "view", "owner/repo"),
                List.of("release", "list"),
                List.of("run", "list"),
                List.of("workflow", "list"),
                List.of("secret", "list"),
                List.of("api", "graphql", "-f", "query=query { viewer { login } }"))) {
            GitHubCommandBroker.validateGh(args);
        }
        GitHubCommandBroker.validateGh(List.of("--repo", "owner/repo", "pr", "view"));
        GitHubCommandBroker.validateGh(List.of("-R", "owner/repo", "api", "/user"));
    }

    @Test
    void apiCannotSendCredentialsToOtherHostsAndRetainsOrdinaryFields() {
        for (List<String> args : List.of(
                List.of("api", "http://api.github.com/rate_limit"),
                List.of("api", "https://attacker.example/collect"))) {
            assertThrows(IllegalArgumentException.class, () -> GitHubCommandBroker.validateGh(args), args.toString());
        }
        GitHubCommandBroker.validateGh(List.of("api", "/repos/owner/repo/issues", "--method", "POST",
                "--raw-field", "title=Example", "--header", "Accept: application/vnd.github+json"));
        GitHubCommandBroker.validateGh(List.of("api", "/user", "-f", "homepage=https://example.test"));
        GitHubCommandBroker.validateGh(List.of("api", "/repos/owner/repo/issues", "-F", "title=Example"));
        GitHubCommandBroker.validateGh(List.of("api", "https://api.github.com/user"));
    }

    @Test
    void apiFileInputsAreCopiedFromTheWorkspaceAndOutsidePathsAreRejected() throws Exception {
        Path workspace = Files.createDirectories(directory.resolve("workspace"));
        Path privateFiles = Files.createDirectories(directory.resolve("broker-private"));
        Path workingDirectory = Files.createDirectories(workspace.resolve("repo"));
        Files.writeString(workingDirectory.resolve("body.json"), "{\"title\":\"Safe\"}");
        List<String> args = new ArrayList<>(List.of("api", "/repos/owner/repo/issues", "-F",
                "body=@body.json", "--input", "body.json"));

        List<Path> staged = GitHubCommandBroker.stageApiFiles(args, workingDirectory, workspace, privateFiles);

        assertEquals(2, staged.size());
        assertEquals("body=@" + staged.get(0), args.get(3));
        assertEquals(staged.get(1).toString(), args.get(5));
        assertEquals("{\"title\":\"Safe\"}", Files.readString(staged.get(0)));
        assertEquals("{\"title\":\"Safe\"}", Files.readString(staged.get(1)));
        staged.forEach(GitHubCommandBrokerTest::delete);

        List<String> outside = new ArrayList<>(List.of("api", "/user", "--input", "/proc/self/environ"));
        assertThrows(IllegalArgumentException.class,
                () -> GitHubCommandBroker.stageApiFiles(outside, workingDirectory, workspace, privateFiles));
        assertThrows(IllegalArgumentException.class,
                () -> GitHubCommandBroker.validateLocalFiles(
                        List.of("release", "upload", "v1", "/proc/self/environ"), workingDirectory, workspace));
        String traversal = workingDirectory.relativize(Path.of("/proc/self/environ")).toString();
        assertThrows(IllegalArgumentException.class,
                () -> GitHubCommandBroker.validateLocalFiles(
                        List.of("gist", "create", traversal), workingDirectory, workspace));

        Path external = Files.createTempFile(directory, "outside-", ".json");
        Path link = workingDirectory.resolve("external.json");
        Files.createSymbolicLink(link, external);
        List<String> linked = new ArrayList<>(List.of("api", "/user", "--input", "external.json"));
        assertThrows(IllegalArgumentException.class,
                () -> GitHubCommandBroker.stageApiFiles(linked, workingDirectory, workspace, privateFiles));
        assertThrows(IllegalArgumentException.class,
                () -> GitHubCommandBroker.validateLocalFiles(
                        List.of("release", "upload", "v1", "external.json"), workingDirectory, workspace));
    }

    @Test
    void brokerAuthorizationRequiresTheCurrentBearerCapability() throws NoSuchAlgorithmException {
        String capability = "a".repeat(43);
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(capability.getBytes(StandardCharsets.US_ASCII));

        assertTrue(GitHubCommandBroker.matchesCapability(digest, "Bearer " + capability));
        assertTrue(!GitHubCommandBroker.matchesCapability(digest, null));
        assertTrue(!GitHubCommandBroker.matchesCapability(digest, "Bearer " + "b".repeat(43)));
        assertTrue(!GitHubCommandBroker.matchesCapability(digest, capability));
        assertTrue(!GitHubCommandBroker.matchesCapability(digest, "Bearer short"));
        assertTrue(!GitHubCommandBroker.matchesCapability(null, "Bearer " + capability));
    }

    @Test
    void brokerCapabilityIsPassedToCurlThroughAPrivateFileNotItsArguments() {
        String script = GitHubCommandBroker.clientScript("gh");

        assertTrue(script.contains("umask 077"));
        assertTrue(script.contains("printf 'Authorization: Bearer %s\\n' \"$broker_key\" > \"$tmp/auth-header\""));
        assertTrue(script.contains("--header \"@$tmp/auth-header\""));
        assertTrue(!script.contains("--header \"Authorization: Bearer $broker_key\""));
    }

    @Test
    void decodesOnlyBoundedNulDelimitedUtf8Requests() {
        byte[] wire = Base64.getEncoder().encode("/workspace\0pr\0view\0".getBytes(StandardCharsets.UTF_8));

        GitHubCommandBroker.Request request = GitHubCommandBroker.decode(wire);

        assertEquals("/workspace", request.workingDirectory());
        assertEquals(List.of("pr", "view"), request.arguments());
        assertThrows(IllegalArgumentException.class, () -> GitHubCommandBroker.decode("invalid".getBytes()));
        assertThrows(IllegalArgumentException.class,
                () -> GitHubCommandBroker.decode(Base64.getEncoder().encode("/workspace\0pr".getBytes())));
    }

    @Test
    void brokeredFetchKeepsExplicitPullRequestRefspecs() {
        assertEquals(List.of("+refs/pull/42/head:refs/remotes/qlawkus-broker/fetch-0"),
                GitHubCommandBroker.fetchRefspecs(List.of("fetch", "--depth", "1", "origin", "refs/pull/42/head")));
        assertEquals(List.of("+refs/pull/42/head:refs/remotes/pull/42/head"),
                GitHubCommandBroker.fetchRefspecs(List.of("fetch", "origin",
                        "+refs/pull/42/head:refs/remotes/pull/42/head")));
    }

    @Test
    void cloneWrapperUnpacksTheShallowBrokerBundleAndSetsTheGithubOrigin() throws Exception {
        Path source = Files.createDirectories(directory.resolve("source"));
        run(source, List.of("/usr/bin/git", "init", "-b", "main", "."));
        for (String message : List.of("older commit", "broker clone fixture")) {
            run(source, List.of("/usr/bin/git", "-c", "user.name=Qlawkus Test", "-c", "user.email=test@example.test",
                    "-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m", message));
        }
        Path brokerRepository = directory.resolve("broker.git");
        run(directory, List.of("/usr/bin/git", "clone", "--bare", "--depth=1", "--single-branch", "--no-tags",
                source.toUri().toString(), brokerRepository.toString()));
        Path bundle = directory.resolve("source.bundle");
        run(brokerRepository, List.of("/usr/bin/git", "bundle", "create", bundle.toString(), "--all"));
        byte[] response = Base64.getEncoder().encode(Files.readAllBytes(bundle));
        String boundary = String.join(",", GitHubCommandBroker.shallowBoundary(brokerRepository));

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String capability = "a".repeat(43);
        server.createContext("/internal/github/git", exchange -> {
            assertEquals("Bearer " + capability, exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("X-Qlawkus-Exit-Code", "0");
            exchange.getResponseHeaders().add("X-Qlawkus-Stderr", "");
            exchange.getResponseHeaders().add("X-Qlawkus-Git-Bundle", "true");
            exchange.getResponseHeaders().add("X-Qlawkus-Git-Shallow", boundary);
            exchange.sendResponseHeaders(200, response.length);
            try (var output = exchange.getResponseBody()) {
                output.write(response);
            }
        });
        server.start();
        try {
            Path helper = directory.resolve("git-bundle-client");
            Files.writeString(helper, GitHubCommandBroker.gitBundleClientScript());
            Files.setPosixFilePermissions(helper, PosixFilePermissions.fromString("rwx------"));
            String quotedHelper = "'" + helper + "'";
            String localGit = "exec /usr/bin/git \"$@\"";
            Map<String, String> clients = Map.of(
                    "inline", GitHubCommandBroker.clientScript("git"),
                    "run-as-command-user", GitHubCommandBroker.clientScript("git", localGit, GitHubCommandBroker
                            .bundleFallbackLine("'" + System.getProperty("user.name") + "'", quotedHelper, "/bin/false")),
                    "run-as-other-user", GitHubCommandBroker.clientScript("git", localGit, GitHubCommandBroker
                            .bundleFallbackLine("'another-user'", "/bin/false", quotedHelper)));
            int port = server.getAddress().getPort();
            Path keyFile = directory.resolve("broker-key");
            Files.writeString(keyFile, capability);
            String cloneUrl = "https://github.com/owner/sample.git";
            List<List<String>> forms = List.of(
                    List.of("clone", cloneUrl, "sample"),
                    List.of("clone", "--depth", "1", cloneUrl, "sample"),
                    List.of("clone", "--depth=1", "--branch", "main", cloneUrl, "sample"),
                    List.of("clone", "--depth", "1", cloneUrl));
            for (var entry : clients.entrySet()) {
                Path client = directory.resolve("git-" + entry.getKey());
                Files.writeString(client, entry.getValue());
                Files.setPosixFilePermissions(client, PosixFilePermissions.fromString("rwx------"));
                for (int i = 0; i < forms.size(); i++) {
                    String scenario = entry.getKey() + " " + forms.get(i);
                    Path workspace = Files.createDirectories(directory.resolve(entry.getKey() + "-" + i));
                    List<String> command = new ArrayList<>(
                            List.of("/bin/sh", "-c", "umask 007; exec \"$@\"", "sh", client.toString()));
                    command.addAll(forms.get(i));
                    ProcessBuilder builder = new ProcessBuilder(command)
                            .directory(workspace.toFile()).redirectErrorStream(true);
                    builder.environment().put("QLAWKUS_GITHUB_BROKER_URL",
                            "http://127.0.0.1:" + port + "/internal/github");
                    builder.environment().put("QLAWKUS_GITHUB_BROKER_KEY_FILE", keyFile.toString());
                    builder.environment().put("TMPDIR", directory.toString());
                    Process process = builder.start();
                    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

                    assertEquals(0, process.waitFor(), scenario + " " + output);
                    assertEquals(cloneUrl, outputOf(workspace,
                            List.of("/usr/bin/git", "-C", "sample", "remote", "get-url", "origin")), scenario);
                    assertEquals("broker clone fixture", outputOf(workspace,
                            List.of("/usr/bin/git", "-C", "sample", "log", "--format=%s")), scenario);
                    assertTrue(Files.getPosixFilePermissions(workspace.resolve("sample/.git/config"))
                            .contains(PosixFilePermission.GROUP_READ), scenario + ": the clone follows the caller's umask");
                }
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void networkCommandsGivenADirectoryStillGoThroughTheBroker() throws Exception {
        Path workspace = Files.createDirectories(directory.resolve("workspace")).toRealPath();
        Path repository = Files.createDirectories(workspace.resolve("nested/sample"));
        run(repository, List.of("/usr/bin/git", "init", "-b", "main", "."));
        List<List<String>> received = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/github/git", exchange -> {
            String payload = new String(Base64.getDecoder().decode(exchange.getRequestBody().readAllBytes()),
                    StandardCharsets.UTF_8);
            received.add(List.of(payload.split("\0")));
            exchange.getResponseHeaders().add("X-Qlawkus-Exit-Code", "0");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            Path client = directory.resolve("git");
            Files.writeString(client, GitHubCommandBroker.clientScript("git"));
            Files.setPosixFilePermissions(client, PosixFilePermissions.fromString("rwx------"));
            Path keyFile = directory.resolve("broker-key");
            Files.writeString(keyFile, "a".repeat(43));
            Map<String, String> environment = Map.of(
                    "QLAWKUS_GITHUB_BROKER_URL",
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/internal/github",
                    "QLAWKUS_GITHUB_BROKER_KEY_FILE", keyFile.toString(), "TMPDIR", directory.toString());

            client(client, workspace, environment, "-C", "nested/sample", "push", "origin", "topic");
            client(client, workspace, environment, "-C", "nested", "-C", "sample", "ls-remote", "origin");
            String local = client(client, workspace, environment, "-C", "nested/sample", "symbolic-ref", "HEAD");

            assertEquals(List.of(List.of(repository.toString(), "push", "origin", "topic"),
                    List.of(repository.toString(), "ls-remote", "origin")), received);
            assertEquals("refs/heads/main", local);
        } finally {
            server.stop(0);
        }
    }

    private static String client(Path client, Path workingDirectory, Map<String, String> environment,
            String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of(client.toString()));
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command).directory(workingDirectory.toFile())
                .redirectErrorStream(true);
        builder.environment().putAll(environment);
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        assertEquals(0, process.waitFor(), output);
        return output;
    }

    @Test
    void githubAttributionUsesTheBrokerClientForCreateViewAndEdit() throws Exception {
        String pullRequestUrl = "https://github.com/owner/sample/pull/42";
        String capability = "b".repeat(43);
        List<List<String>> requests = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/github/gh", exchange -> {
            assertEquals("Bearer " + capability, exchange.getRequestHeaders().getFirst("Authorization"));
            GitHubCommandBroker.Request request = GitHubCommandBroker.decode(exchange.getRequestBody().readAllBytes());
            requests.add(request.arguments());
            int commandIndex = request.arguments().get(0).equals("--repo") ? 2 : 0;
            String output = switch (request.arguments().get(commandIndex) + " " + request.arguments().get(commandIndex + 1)) {
                case "pr create" -> pullRequestUrl + "\n";
                case "pr view" -> "A useful description";
                case "pr edit" -> "";
                default -> throw new IllegalArgumentException(request.arguments().toString());
            };
            byte[] body = output.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("X-Qlawkus-Exit-Code", "0");
            exchange.getResponseHeaders().add("X-Qlawkus-Stderr", "");
            exchange.sendResponseHeaders(200, body.length);
            try (var response = exchange.getResponseBody()) {
                response.write(body);
            }
        });
        server.start();
        try {
            Path client = directory.resolve("gh-broker-client");
            Files.writeString(client, GitHubCommandBroker.clientScript("gh"));
            Files.setPosixFilePermissions(client, PosixFilePermissions.fromString("rwx------"));
            Path wrapper = directory.resolve("gh");
            Files.writeString(wrapper, GitHubAttribution.ghWrapper(client.toString()));
            Files.setPosixFilePermissions(wrapper, PosixFilePermissions.fromString("rwx------"));
            Path keyFile = directory.resolve("broker-key");
            Files.writeString(keyFile, capability);

            ProcessBuilder builder = new ProcessBuilder(wrapper.toString(), "--repo", "owner/sample", "pr", "create",
                    "--title", "Example")
                    .directory(directory.toFile()).redirectErrorStream(true);
            builder.environment().put("QLAWKUS_GITHUB_BROKER_URL",
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/internal/github");
            builder.environment().put("QLAWKUS_GITHUB_BROKER_KEY_FILE", keyFile.toString());
            builder.environment().remove("GH_TOKEN");
            Process process = builder.start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

            assertEquals(0, process.waitFor(), output);
            assertTrue(output.contains(pullRequestUrl), output);
            assertEquals(3, requests.size(), requests.toString());
            assertEquals(List.of("--repo", "owner/sample", "pr", "create", "--title", "Example"), requests.get(0));
            assertEquals(List.of("pr", "view", pullRequestUrl, "--json", "body", "--jq", ".body"), requests.get(1));
            assertEquals("pr", requests.get(2).get(0));
            assertEquals("edit", requests.get(2).get(1));
            assertTrue(requests.get(2).get(4).contains(GitHubAttribution.SIGNATURE), requests.get(2).toString());
        } finally {
            server.stop(0);
        }
    }

    private static void run(Path directory, List<String> command) throws Exception {
        Process process = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", command) + "\n" + output);
    }

    private static void delete(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private static String outputOf(Path directory, List<String> command) throws Exception {
        Process process = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        assertEquals(0, process.waitFor(), output);
        return output;
    }
}
