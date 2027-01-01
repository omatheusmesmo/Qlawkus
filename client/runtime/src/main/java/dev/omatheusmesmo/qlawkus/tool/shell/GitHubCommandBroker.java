package dev.omatheusmesmo.qlawkus.tool.shell;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.jgit.errors.ConfigInvalidException;
import org.eclipse.jgit.lib.Config;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;

/**
 * Runs authenticated GitHub CLI and remote Git operations as the application user. The only
 * credential-bearing environment belongs to these broker-owned processes; commands started for the
 * model receive tokenless client wrappers instead.
 */
@ApplicationScoped
public class GitHubCommandBroker {

    /**
     * Lets {@code git -C <directory> push} and the other network commands reach the broker: they are
     * recognised by the first argument, so the wrapper enters the directory and drops the option first.
     * Every other command is passed to git untouched.
     */
    private static final String CHANGE_DIRECTORY_FOR_NETWORK_COMMANDS = "subcommand() {\n"
            + "  while [ \"${1-}\" = -C ] && [ $# -ge 2 ]; do shift 2; done\n"
            + "  printf '%s' \"${1-}\"\n"
            + "}\n"
            + "case \"$(subcommand \"$@\")\" in\n"
            + "  clone|push|ls-remote|fetch|pull)\n"
            + "    while [ \"${1-}\" = -C ] && [ $# -ge 2 ]; do\n"
            + "      if [ -n \"$2\" ]; then CDPATH= cd -P -- \"$2\" || exit 128; fi\n"
            + "      shift 2\n"
            + "    done ;;\n"
            + "esac\n";

    /** Footer appended to pull requests created for the owner. */
    public static final String PULL_REQUEST_FOOTER = GitHubAttribution.SIGNATURE;

    static final int MAX_REQUEST_BYTES = 64 * 1024;
    private static final int MAX_ARGUMENTS = 128;
    private static final int MAX_ARGUMENT_CHARS = 8192;
    private static final int MAX_SHALLOW_COMMITS = 512;
    /**
     * Gives {@code git clone} the shallow boundary through its template directory, which it copies
     * into the new repository before checking that the bundle holds every object it needs.
     */
    private static final String SEED_SHALLOW_TEMPLATE = "case \"$shallow\" in\n"
            + "  '') ;;\n"
            + "  *[!0-9a-f,]*) echo 'GitHub broker response is invalid' >&2; exit 1 ;;\n"
            + "  *) mkdir \"$tmp/template\" && printf '%s\\n' \"$shallow\" | tr ',' '\\n' > \"$tmp/template/shallow\" || exit 1\n"
            + "     set -- \"$@\" \"--template=$tmp/template\" ;;\n"
            + "esac\n";
    /** Run by the run-as user, so the directory is its own from the start and only it can read the key. */
    private static final String STORE_CAPABILITY = """
            set -eu; umask 077
            directory=$(mktemp -d "$TMPDIR/qlawkus-gh-auth-XXXXXXXXXX")
            trap 'rm -rf -- "$directory"' EXIT HUP INT TERM
            printf '%s' "$QLAWKUS_GITHUB_BROKER_KEY" > "$directory/key"
            trap - EXIT HUP INT TERM
            printf '%s\\n' "$directory/key"
            """;
    private static final Pattern OBJECT_ID = Pattern.compile("[0-9a-f]{40}(?:[0-9a-f]{24})?");
    private static final String HAVE_REFS = "refs/qlawkus-have/";
    private static final byte[] EMPTY_PACK = HexFormat.of()
            .parseHex("5041434b0000000200000000029d08823bd8a8eab510ad6ac75c823cfd3ed31e");
    private static final int MAX_STDOUT_BYTES = 48 * 1024 * 1024;
    private static final int MAX_STDERR_BYTES = 4096;
    private static final int MAX_BUNDLE_BYTES = 32 * 1024 * 1024;
    private static final long MAX_REMOTE_REPOSITORY_KIB = 512L * 1024;
    private static final int MAX_API_FILE_BYTES = 8 * 1024 * 1024;
    private static final int MAX_API_FILES_BYTES = 16 * 1024 * 1024;
    private static final int MAX_REPOSITORY_CONFIG_BYTES = 1024 * 1024;
    private static final int MAX_GIT_METADATA_FILE_BYTES = 4096;
    private static final int MAX_PACKED_REFS_BYTES = 4 * 1024 * 1024;
    private static final int MAX_PUSH_REFS = 10_000;
    private static final int MAX_OBJECT_ALTERNATES = 32;
    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(90);
    private static final Pattern SAFE_REF = Pattern.compile("[A-Za-z0-9_./@:+-]{1,240}");
    private static final Pattern SAFE_DEPTH = Pattern.compile("[0-9]{1,6}");
    private static final String OWNER_ONLY = "rwx------";
    private static final String OWNER_AND_GROUP = "rwxr-x---";

    private final ChildEnvironment childEnvironment;
    private final TaskLedgers ledgers;
    private final ConversationTokens conversations;
    private final RunAsLauncher runAs;
    private final GitHubConnection connection;

    @ConfigProperty(name = "quarkus.http.port", defaultValue = "8080")
    int httpPort;

    private final WorkspaceConfinement confinement;
    private final SecretRedactor redactor;

    volatile Path privateConfigDirectory;
    private final SecureRandom random = new SecureRandom();
    private volatile Path clientDirectory;
    private volatile Path emptyTemplateDirectory;
    private volatile Path agentCapabilityDirectory;
    private volatile Path brokerKeyFile;
    volatile String brokerCapability;
    private volatile byte[] brokerCapabilityDigest;
    volatile String ghExecutable;
    volatile String gitExecutable;

    @Inject
    public GitHubCommandBroker(ChildEnvironment childEnvironment, TaskLedgers ledgers, ConversationTokens conversations,
            RunAsLauncher runAs, GitHubConnection connection, WorkspaceConfinement confinement, SecretRedactor redactor) {
        this.childEnvironment = childEnvironment;
        this.ledgers = ledgers;
        this.conversations = conversations;
        this.runAs = runAs;
        this.connection = connection;
        this.confinement = confinement;
        this.redactor = redactor;
    }

    /** Makes the clients when there are none yet. Once made they stay, because an open terminal uses them. */
    synchronized Optional<String> prepare() {
        return privateConfigDirectory == null ? configure() : Optional.empty();
    }

    /** Gives commands started from now on the clients, with the author of the connection in use. */
    synchronized void attach() {
        if (privateConfigDirectory != null) {
            enableClients(clientDirectory, brokerKeyFile);
        }
    }

    /** Takes the clients from commands started from now on, which then use git as if GitHub was never connected. */
    synchronized void detach() {
        runAs.clearGitHubWrapper();
    }

    private void enableClients(Path clients, Path keyFile) {
        Optional<GitHubConnection.Connection> current = connection.current();
        runAs.enableGitHubWrapper(clients, clients.resolve("hooks"), "http://127.0.0.1:" + httpPort + "/internal/github",
                keyFile, current.flatMap(GitHubConnection.Connection::gitName),
                current.flatMap(GitHubConnection.Connection::gitEmail));
    }

    /** Creates tokenless shell clients and a private gh configuration directory. */
    public synchronized Optional<String> configure() {
        Path oldAgentCapabilityDirectory = agentCapabilityDirectory;
        runAs.clearGitHubWrapper();
        removeAgentCapability(oldAgentCapabilityDirectory);
        removeTree(clientDirectory);
        removeTree(privateConfigDirectory);
        clientDirectory = null;
        privateConfigDirectory = null;
        emptyTemplateDirectory = null;
        agentCapabilityDirectory = null;
        clearBrokerCapability();
        ghExecutable = null;
        gitExecutable = null;
        if (!runAs.enabled()) {
            return Optional.of("The GitHub broker requires qlawkus.shell.run-as to isolate its commands");
        }
        String path = System.getenv().getOrDefault("PATH", RunAsLauncher.DEFAULT_PATH);
        Optional<String> gh = findExecutable("gh", path);
        Optional<String> git = findExecutable("git", path);
        if (gh.isEmpty() || git.isEmpty()) {
            return Optional.of("GitHub commands are unavailable because gh or git is not installed");
        }
        Path privateDirectory = null;
        Path clientDirectory = null;
        Path agentCapabilityDirectory = null;
        try {
            String brokerCapability = newBrokerCapability();
            Path brokerKeyFile = provisionAgentCapability(brokerCapability);
            agentCapabilityDirectory = brokerKeyFile.getParent();
            int group = runAs.groupId()
                    .orElseThrow(() -> new IOException("The group of the run-as account is unknown"));

            privateDirectory = createPrivateDirectory("qlawkus-gh-private-");
            Path templateDirectory = Files.createDirectory(privateDirectory.resolve("template"));
            ownerOnly(templateDirectory);
            clientDirectory = createPrivateDirectory("qlawkus-gh-client-");
            Path hooks = Files.createDirectory(clientDirectory.resolve("hooks"));
            shareWithGroup(hooks, group);
            enableClients(clientDirectory, brokerKeyFile);
            Path ghClient = clientDirectory.resolve("gh-broker-client");
            Path gitClient = clientDirectory.resolve("git");
            Path gitBundleClient = clientDirectory.resolve("git-bundle-client");
            writeExecutable(ghClient, clientScript("gh"), group);
            writeExecutable(gitBundleClient, gitBundleClientScript(), group);
            writeExecutable(gitClient, clientScript("git", runAsGitFallback(), runAsBundleFallback(gitBundleClient)),
                    group);
            Path ghWrapper = clientDirectory.resolve("gh");
            writeExecutable(ghWrapper, GitHubAttribution.ghWrapper(ghClient.toString()), group);
            writeExecutable(hooks.resolve("prepare-commit-msg"), GitHubAttribution.commitHook(), group);
            shareWithGroup(clientDirectory, group);

            this.privateConfigDirectory = privateDirectory;
            this.emptyTemplateDirectory = templateDirectory;
            this.clientDirectory = clientDirectory;
            this.agentCapabilityDirectory = agentCapabilityDirectory;
            this.brokerKeyFile = brokerKeyFile;
            this.brokerCapability = brokerCapability;
            this.brokerCapabilityDigest = digest(brokerCapability);
            this.ghExecutable = gh.get();
            this.gitExecutable = git.get();
            return Optional.empty();
        } catch (IOException | RuntimeException failure) {
            runAs.clearGitHubWrapper();
            this.privateConfigDirectory = null;
            this.emptyTemplateDirectory = null;
            this.clientDirectory = null;
            this.agentCapabilityDirectory = null;
            clearBrokerCapability();
            this.ghExecutable = null;
            this.gitExecutable = null;
            removeAgentCapability(agentCapabilityDirectory);
            removeTree(clientDirectory);
            removeTree(privateDirectory);
            return Optional.of("The isolated GitHub command clients could not be prepared");
        }
    }

    /** Returns whether a loopback client supplied the current, per-start broker capability. */
    public boolean authorized(String authorization) {
        return matchesCapability(brokerCapabilityDigest, authorization);
    }

    static boolean matchesCapability(byte[] expected, String authorization) {
        if (expected == null || authorization == null || !authorization.startsWith("Bearer ")) {
            return false;
        }
        String candidate = authorization.substring("Bearer ".length());
        if (!candidate.matches("[A-Za-z0-9_-]{43}")) {
            return false;
        }
        return MessageDigest.isEqual(expected, digest(candidate));
    }

    private String newBrokerCapability() {
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private void clearBrokerCapability() {
        brokerCapability = null;
        byte[] old = brokerCapabilityDigest;
        brokerCapabilityDigest = null;
        if (old != null) {
            Arrays.fill(old, (byte) 0);
        }
    }

    private String runAsGitFallback() {
        String asAgent = runAs.shellLine(runAsCommand(List.of("/usr/bin/git")));
        String agentUser = runAs.shellLine(List.of(runAs.user()));
        return "if [ \"$(/usr/bin/id -un)\" = " + agentUser + " ]; then unset GH_TOKEN; exec /usr/bin/git \"$@\"; fi; "
                + "unset GH_TOKEN; exec " + asAgent + " \"$@\"";
    }

    private String runAsBundleFallback(Path helper) {
        String asAgent = runAs.shellLine(runAsCommand(List.of(helper.toString())));
        String agentUser = runAs.shellLine(List.of(runAs.user()));
        return bundleFallbackLine(agentUser, runAs.shellLine(List.of(helper.toString())), asAgent);
    }

    static String bundleFallbackLine(String agentUser, String direct, String asAgent) {
        return "{ if [ \"$(/usr/bin/id -un)\" = " + agentUser + " ]; then exec " + direct
                + " \"$@\"; fi; unset GH_TOKEN; exec " + asAgent + " \"$@\"; }";
    }

    /** The commits where a shallow clone cut the history, which a Git bundle does not carry. */
    static List<String> shallowBoundary(Path gitDirectory) throws IOException {
        Path shallow = gitDirectory.resolve("shallow");
        if (!Files.isRegularFile(shallow, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        try (Stream<String> lines = Files.lines(shallow, StandardCharsets.US_ASCII)) {
            return lines.map(String::strip)
                    .filter(line -> OBJECT_ID.matcher(line).matches())
                    .limit(MAX_SHALLOW_COMMITS)
                    .toList();
        }
    }

    private List<String> runAsCommand(List<String> command) {
        Map<String, String> environment = new java.util.TreeMap<>(runAs.environment());
        environment.remove("QLAWKUS_GITHUB_BROKER_URL");
        environment.remove("QLAWKUS_GITHUB_BROKER_KEY_FILE");
        List<String> result = new ArrayList<>(List.of("/usr/bin/sudo", "-n", "-u", runAs.user(), "/usr/bin/env", "-i"));
        environment.forEach((name, value) -> result.add(name + "=" + value));
        result.addAll(command);
        return List.copyOf(result);
    }

    /** Has the run-as user store the capability in a directory it makes for itself, and returns the file. */
    private Path provisionAgentCapability(String capability) throws IOException {
        RunAsLauncher.Launch launch = runAs.launch(List.of("/bin/sh", "-c", STORE_CAPABILITY),
                Map.of("QLAWKUS_GITHUB_BROKER_KEY", capability));
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(launch.command())
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            builder.environment().clear();
            builder.environment().putAll(runAs.environment());
            process = builder.start();
            launch.feed(process);
            process.getOutputStream().close();
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                runAs.destroyTree(process);
                throw new IOException("The run-as account could not create the broker capability file");
            }
            byte[] output = readLimited(process.getInputStream(), 1024);
            Path keyFile = Path.of(new String(output, StandardCharsets.UTF_8).strip());
            if (process.exitValue() != 0 || !RunAsLauncher.isBrokerKeyFile(keyFile)) {
                throw new IOException("The run-as account could not create the broker capability file");
            }
            return keyFile;
        } catch (InterruptedException interrupted) {
            if (process != null) {
                runAs.destroyTree(process);
            }
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while creating the broker capability file", interrupted);
        } catch (IOException | RuntimeException failure) {
            if (process != null && process.isAlive()) {
                runAs.destroyTree(process);
            }
            throw failure;
        }
    }

    private void removeAgentCapability(Path directory) {
        if (!runAs.enabled() || directory == null || !RunAsLauncher.isBrokerKeyFile(directory.resolve("key"))) {
            return;
        }
        Process process = null;
        try {
            RunAsLauncher.Launch launch = runAs.launch(List.of("/bin/rm", "-rf", "--", directory.toString()), Map.of());
            ProcessBuilder builder = new ProcessBuilder(launch.command()).redirectErrorStream(true);
            builder.environment().clear();
            builder.environment().putAll(runAs.environment());
            process = builder.start();
            process.getOutputStream().close();
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                runAs.destroyTree(process);
            }
        } catch (IOException failure) {
            if (process != null) {
                runAs.destroyTree(process);
            }
        } catch (InterruptedException interrupted) {
            if (process != null) {
                runAs.destroyTree(process);
            }
            Thread.currentThread().interrupt();
        }
    }

    /** Whether the broker is configured with a token, run-as and private config directory. */
    public boolean available() {
        String token = childEnvironment.configuredSecrets().get(ChildEnvironment.GH_TOKEN);
        return runAs.enabled() && token != null && !token.isBlank() && privateConfigDirectory != null;
    }

    /** Encodes a working directory and argv in the broker's base64 NUL-delimited request format. */
    public static byte[] encode(Path workingDirectory, List<String> arguments) {
        StringBuilder payload = new StringBuilder();
        payload.append(workingDirectory).append('\0');
        for (String argument : arguments) {
            payload.append(argument).append('\0');
        }
        return Base64.getEncoder().encode(payload.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Runs a decoded, bounded command request and returns separate, redacted output streams. */
    public CommandResult gh(byte[] request) {
        return gh(request, null);
    }

    /**
     * Runs a {@code gh} request for the command that carried {@code conversationToken}, and records the pull requests
     * or issues it created in the ledger of that command's conversation.
     */
    public CommandResult gh(byte[] request, String conversationToken) {
        CommandResult result = run("gh", request);
        recordCreations(conversationToken, argumentsOf(request), result);
        return result;
    }

    /** Runs a decoded, bounded Git request and returns separate, redacted output streams. */
    public CommandResult git(byte[] request) {
        return run("git", request);
    }

    private CommandResult run(String tool, byte[] request) {
        String token = childEnvironment.configuredSecrets().get(ChildEnvironment.GH_TOKEN);
        if (!runAs.enabled() || token == null || token.isBlank() || privateConfigDirectory == null) {
            return CommandResult.rejected("The GitHub connection is not available");
        }
        try {
            Request decoded = decode(request);
            Path cwd = confinedDirectory(decoded.workingDirectory());
            List<String> args = new ArrayList<>(decoded.arguments());
            List<String> command;
            Map<String, String> environment;
            if (tool.equals("gh")) {
                validateGh(args);
                validateLocalFiles(args, cwd, confinement.getWorkspacePath());
                List<Path> stagedInputs = stageApiFiles(args, cwd, confinement.getWorkspacePath(), privateConfigDirectory);
                try {
                    command = new ArrayList<>(List.of(ghExecutable));
                    command.addAll(args);
                    environment = ghEnvironment(token);
                    return execute(command, cwd, environment);
                } finally {
                    stagedInputs.forEach(GitHubCommandBroker::removeTree);
                }
            } else {
                validateGit(args, cwd);
                return executeGit(args, cwd, token);
            }
        } catch (IllegalArgumentException failure) {
            return CommandResult.rejected(failure.getMessage());
        } catch (IOException failure) {
            return CommandResult.rejected("The GitHub command could not be started");
        }
    }

    private static List<String> argumentsOf(byte[] request) {
        try {
            return decode(request).arguments();
        } catch (IllegalArgumentException failure) {
            return List.of();
        }
    }

    private void recordCreations(String conversationToken, List<String> args, CommandResult result) {
        Optional<String> conversation = conversations.conversationOf(conversationToken);
        if (conversation.isEmpty()) {
            return;
        }
        GitHubCreatedItems.from(args, result.exitCode(), result.stdout())
                .forEach(url -> ledgers.recordCreated(conversation.get(), url));
    }

    private CommandResult execute(List<String> command, Path cwd, Map<String, String> environment)
            throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command).directory(cwd.toFile());
        // Rebuild with a scrubbed environment so neither GH nor Git inherits the application process environment.
        builder.environment().clear();
        builder.environment().putAll(environment);
        Process process = builder.start();
        ProcessHandle handle = process.toHandle();
        process.getOutputStream().close();
        Process active = process;
        CompletableFuture<byte[]> out = CompletableFuture
                .supplyAsync(() -> readLimited(active.getInputStream(), MAX_STDOUT_BYTES));
        CompletableFuture<byte[]> err = CompletableFuture
                .supplyAsync(() -> readLimited(active.getErrorStream(), MAX_STDERR_BYTES));
        try {
            if (!process.waitFor(COMMAND_TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
                handle.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                return CommandResult.rejected("The GitHub command timed out");
            }
            String outText = new String(out.join(), StandardCharsets.UTF_8);
            String errText = new String(err.join(), StandardCharsets.UTF_8);
            if (toolStatusHasToken(outText, errText)) {
                outText = hideTokenStatus(outText);
                errText = hideTokenStatus(errText);
            }
            return new CommandResult(redactor.redact(outText), redactor.redact(errText), process.exitValue(), false);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            handle.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            return CommandResult.rejected("The GitHub command was interrupted");
        }
    }

    private boolean toolStatusHasToken(String stdout, String stderr) {
        return stdout.lines().anyMatch(line -> line.toLowerCase().contains("token:"))
                || stderr.lines().anyMatch(line -> line.toLowerCase().contains("token:"));
    }

    private static String hideTokenStatus(String output) {
        return output.lines()
                .filter(line -> !line.toLowerCase().contains("token:"))
                .reduce((left, right) -> left + System.lineSeparator() + right)
                .orElse("");
    }

    private Map<String, String> ghEnvironment(String token) {
        return Map.ofEntries(
                Map.entry("HOME", privateConfigDirectory.toString()),
                Map.entry("GH_CONFIG_DIR", privateConfigDirectory.toString()),
                Map.entry("GH_TOKEN", token),
                Map.entry("GH_HOST", "github.com"),
                Map.entry("GH_PROMPT_DISABLED", "1"),
                Map.entry("GH_BROWSER", "/bin/false"),
                Map.entry("BROWSER", "/bin/false"),
                Map.entry("GH_EDITOR", "/bin/false"),
                Map.entry("GIT_EDITOR", "/bin/false"),
                Map.entry("VISUAL", "/bin/false"),
                Map.entry("EDITOR", "/bin/false"),
                Map.entry("GH_PAGER", "cat"),
                Map.entry("PAGER", "cat"),
                Map.entry("GIT_PAGER", "cat"),
                Map.entry("GH_NO_UPDATE_NOTIFIER", "1"),
                Map.entry("GIT_CONFIG_NOSYSTEM", "1"),
                Map.entry("GIT_CONFIG_GLOBAL", "/dev/null"),
                Map.entry("GIT_TERMINAL_PROMPT", "0"),
                Map.entry("GIT_CONFIG_COUNT", "12"),
                Map.entry("GIT_CONFIG_KEY_0", "core.hooksPath"),
                Map.entry("GIT_CONFIG_VALUE_0", "/dev/null"),
                Map.entry("GIT_CONFIG_KEY_1", "core.fsmonitor"),
                Map.entry("GIT_CONFIG_VALUE_1", "false"),
                Map.entry("GIT_CONFIG_KEY_2", "core.sshCommand"),
                Map.entry("GIT_CONFIG_VALUE_2", "/bin/false"),
                Map.entry("GIT_CONFIG_KEY_3", "protocol.allow"),
                Map.entry("GIT_CONFIG_VALUE_3", "never"),
                Map.entry("GIT_CONFIG_KEY_4", "protocol.https.allow"),
                Map.entry("GIT_CONFIG_VALUE_4", "always"),
                Map.entry("GIT_CONFIG_KEY_5", "protocol.file.allow"),
                Map.entry("GIT_CONFIG_VALUE_5", "never"),
                Map.entry("GIT_CONFIG_KEY_6", "protocol.ext.allow"),
                Map.entry("GIT_CONFIG_VALUE_6", "never"),
                Map.entry("GIT_CONFIG_KEY_7", "credential.helper"),
                Map.entry("GIT_CONFIG_VALUE_7", ""),
                Map.entry("GIT_CONFIG_KEY_8", "diff.external"),
                Map.entry("GIT_CONFIG_VALUE_8", ""),
                Map.entry("GIT_CONFIG_KEY_9", "submodule.recurse"),
                Map.entry("GIT_CONFIG_VALUE_9", "false"),
                Map.entry("GIT_CONFIG_KEY_10", "core.editor"),
                Map.entry("GIT_CONFIG_VALUE_10", "/bin/false"),
                Map.entry("GIT_CONFIG_KEY_11", "core.pager"),
                Map.entry("GIT_CONFIG_VALUE_11", "cat"),
                Map.entry("PATH", clientDirectory + ":" + RunAsLauncher.DEFAULT_PATH),
                Map.entry("QLAWKUS_GITHUB_BROKER_URL", "http://127.0.0.1:" + httpPort + "/internal/github"),
                Map.entry("QLAWKUS_GITHUB_BROKER_CAPABILITY", brokerCapability),
                Map.entry("TMPDIR", "/tmp"));
    }

    private Map<String, String> gitEnvironment(String token) {
        return Map.ofEntries(
                Map.entry("HOME", privateConfigDirectory.toString()),
                Map.entry("GH_CONFIG_DIR", privateConfigDirectory.toString()),
                Map.entry("GH_TOKEN", token),
                Map.entry("GH_HOST", "github.com"),
                Map.entry("GH_PROMPT_DISABLED", "1"),
                Map.entry("GIT_CONFIG_NOSYSTEM", "1"),
                Map.entry("GIT_CONFIG_GLOBAL", "/dev/null"),
                Map.entry("GIT_TERMINAL_PROMPT", "0"),
                Map.entry("PATH", System.getenv().getOrDefault("PATH", RunAsLauncher.DEFAULT_PATH)),
                Map.entry("TMPDIR", "/tmp"));
    }

    private Map<String, String> safeGitEnvironment() {
        return Map.ofEntries(
                Map.entry("HOME", privateConfigDirectory.toString()),
                Map.entry("GIT_CONFIG_NOSYSTEM", "1"),
                Map.entry("GIT_CONFIG_GLOBAL", "/dev/null"),
                Map.entry("GIT_TERMINAL_PROMPT", "0"),
                Map.entry("PATH", System.getenv().getOrDefault("PATH", RunAsLauncher.DEFAULT_PATH)),
                Map.entry("TMPDIR", "/tmp"));
    }

    private List<String> gitCommand(List<String> args) {
        List<String> command = new ArrayList<>();
        command.add(gitExecutable);
        addTrustedGitConfig(command);
        List<String> safeArgs = new ArrayList<>(args);
        if (args.get(0).equals("clone") && args.stream().noneMatch(arg -> arg.equals("--template")
                || arg.startsWith("--template="))) {
            safeArgs.add(1, "--template=" + emptyTemplateDirectory);
        }
        command.addAll(safeArgs);
        return command;
    }

    private List<String> tempGitCommand(Path gitDirectory, List<String> args) {
        List<String> command = new ArrayList<>();
        command.add(gitExecutable);
        addTrustedGitConfig(command);
        command.add("-C");
        command.add(gitDirectory.toString());
        command.addAll(args);
        return command;
    }

    private static void addTrustedGitConfig(List<String> command) {
        command.add("-c");
        command.add("core.hooksPath=/dev/null");
        command.add("-c");
        command.add("credential.helper=");
        command.add("-c");
        command.add("credential.https://github.com.helper=!gh auth git-credential");
        command.add("-c");
        command.add("core.fsmonitor=false");
        command.add("-c");
        command.add("http.proxy=");
        command.add("-c");
        command.add("http.https://github.com.proxy=");
        command.add("-c");
        command.add("http.extraHeader=");
        command.add("-c");
        command.add("http.https://github.com/.extraHeader=");
    }

    private CommandResult executeGit(List<String> args, Path cwd, String token) throws IOException {
        String operation = args.get(0);
        if (operation.equals("clone")) {
            String remote = args.get(cloneRemoteIndex(args));
            enforceRemoteSize(remote, token);
            Path temporaryGitDirectory = Files.createTempDirectory(privateConfigDirectory, "git-clone-");
            try {
                List<String> clone = new ArrayList<>(List.of("clone", "--bare", "--template=" + emptyTemplateDirectory));
                boolean depthSpecified = false;
                boolean singleBranch = false;
                boolean noTags = false;
                for (int i = 1; i < args.size(); i++) {
                    String arg = args.get(i);
                    if (arg.equals("--branch") || arg.equals("-b") || arg.equals("--depth")) {
                        clone.add(arg);
                        clone.add(args.get(++i));
                        depthSpecified |= arg.equals("--depth");
                    } else if (arg.startsWith("--depth=")) {
                        clone.add(arg);
                        depthSpecified = true;
                    } else if (arg.equals("--single-branch")) {
                        clone.add(arg);
                        singleBranch = true;
                    } else if (arg.equals("--no-tags")) {
                        clone.add(arg);
                        noTags = true;
                    } else if (arg.equals("--quiet") || arg.equals("--verbose")) {
                        clone.add(arg);
                    }
                }
                if (!depthSpecified) {
                    clone.add("--depth=1");
                }
                if (!singleBranch) {
                    clone.add("--single-branch");
                }
                if (!noTags) {
                    clone.add("--no-tags");
                }
                clone.add(remote);
                clone.add(temporaryGitDirectory.toString());
                CommandResult cloned = execute(gitCommand(clone), privateConfigDirectory, gitEnvironment(token));
                if (cloned.exitCode() != 0) {
                    return cloned;
                }
                return bundleResult(temporaryGitDirectory, cloned.stderr());
            } finally {
                removeTree(temporaryGitDirectory);
            }
        }

        String remote = requestedRemote(args, cwd)
                .orElseThrow(() -> new IllegalArgumentException("The GitHub remote could not be resolved"));
        if (operation.equals("fetch") || operation.equals("pull")) {
            enforceRemoteSize(remote, token);
        }
        Path temporaryGitDirectory = createBareRepository(remote);
        try {
            if (operation.equals("ls-remote")) {
                List<String> command = tempGitCommand(temporaryGitDirectory, lsRemoteArguments(args));
                return execute(command, temporaryGitDirectory, gitEnvironment(token));
            }
            if (operation.equals("push")) {
                RepositoryInfo source = repositoryInfo(cwd).orElseThrow();
                copyPushRefs(source.commonDirectory(), source.gitDirectory(), temporaryGitDirectory);
                borrowObjects(source.commonDirectory(), temporaryGitDirectory);
                List<String> pushArgs = pushArguments(args, temporaryGitDirectory);
                return execute(tempGitCommand(temporaryGitDirectory, pushArgs), temporaryGitDirectory,
                        gitEnvironment(token));
            }
            if (operation.equals("fetch") || operation.equals("pull")) {
                Optional<RepositoryInfo> repository = repositoryInfo(cwd);
                if (repository.isPresent()) {
                    Path source = repository.get().commonDirectory();
                    borrowObjects(source, temporaryGitDirectory);
                    declareHaves(source, temporaryGitDirectory);
                }
                List<String> fetch = new ArrayList<>(List.of("fetch", "origin"));
                if (operation.equals("pull")) {
                    String branch = pullBranch(args, cwd);
                    fetch.add(1, "--no-tags");
                    fetch.add("+refs/heads/" + branch + ":refs/heads/" + branch);
                } else {
                    List<String> requestedRefs = fetchRefspecs(args);
                    if (requestedRefs.isEmpty()) {
                        fetch.add("+refs/heads/*:refs/heads/*");
                        fetch.add("+refs/tags/*:refs/tags/*");
                    } else {
                        fetch.addAll(requestedRefs);
                    }
                }
                CommandResult fetched = execute(tempGitCommand(temporaryGitDirectory, fetch), temporaryGitDirectory,
                        gitEnvironment(token));
                if (fetched.exitCode() != 0) {
                    return fetched;
                }
                return updateBundle(temporaryGitDirectory, fetched.stderr());
            }
            return CommandResult.rejected("This Git operation is not available through the broker");
        } finally {
            removeTree(temporaryGitDirectory);
        }
    }

    private void enforceRemoteSize(String remote, String token) {
        if (!isGitHubUrl(remote)) {
            throw new IllegalArgumentException("The GitHub broker only accepts HTTPS remotes on github.com");
        }
        String repository = remote.substring("https://github.com/".length());
        if (repository.endsWith(".git")) {
            repository = repository.substring(0, repository.length() - ".git".length());
        }
        CommandResult response;
        try {
            response = execute(List.of(ghExecutable, "api", "repos/" + repository, "--jq", ".size"),
                    privateConfigDirectory, ghEnvironment(token));
        } catch (IOException failure) {
            throw new IllegalArgumentException("The GitHub repository size could not be checked");
        }
        String size = response.stdout().strip();
        if (response.exitCode() != 0 || !size.matches("[0-9]{1,12}")) {
            throw new IllegalArgumentException("The GitHub repository size could not be checked");
        }
        if (Long.parseLong(size) > MAX_REMOTE_REPOSITORY_KIB) {
            throw new IllegalArgumentException("The GitHub repository is larger than the broker limit");
        }
    }

    static List<String> lsRemoteArguments(List<String> args) {
        List<String> options = new ArrayList<>();
        List<String> patterns = new ArrayList<>();
        for (String arg : args.subList(1, args.size())) {
            if (arg.startsWith("-")) {
                options.add(arg);
            } else if (!arg.equals("origin") && !isGitHubUrl(arg)) {
                patterns.add(arg);
            }
        }
        List<String> result = new ArrayList<>(List.of("ls-remote"));
        result.addAll(options);
        result.add("origin");
        result.addAll(patterns);
        return result;
    }

    static List<String> fetchRefspecs(List<String> args) {
        List<String> result = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            String arg = args.get(i);
            if (arg.equals("--depth")) {
                i++;
                continue;
            }
            if (arg.startsWith("--depth=") || arg.startsWith("-")) {
                continue;
            }
            if (arg.equals("origin") || isGitHubUrl(arg)) {
                continue;
            }
            String refspec = arg;
            int separator = refspec.indexOf(':');
            String source = separator >= 0 ? refspec.substring(0, separator) : refspec;
            String destination = separator >= 0 ? refspec.substring(separator + 1) : "";
            if (source.startsWith("+")) {
                source = source.substring(1);
            }
            if (source.isBlank() || source.startsWith("-") || source.contains("..") || source.contains("//")
                    || (!destination.isEmpty() && (!destination.startsWith("refs/")
                            || destination.contains("..") || destination.contains("//")))) {
                throw new IllegalArgumentException("The Git fetch refspec is invalid");
            }
            if (destination.isEmpty()) {
                destination = "refs/remotes/qlawkus-broker/fetch-" + result.size();
            } else if (destination.startsWith("refs/remotes/origin/")) {
                destination = "refs/heads/" + destination.substring("refs/remotes/origin/".length());
            }
            result.add("+" + source + ":" + destination);
        }
        return List.copyOf(result);
    }

    private CommandResult bundleResult(Path gitDirectory, String stderr) throws IOException {
        Path bundle = gitDirectory.resolve("remote.bundle");
        CommandResult bundled = execute(tempGitCommand(gitDirectory,
                List.of("bundle", "create", bundle.toString(), "--all")), gitDirectory, safeGitEnvironment());
        if (bundled.exitCode() != 0) {
            return CommandResult.rejected("Git refs could not be returned to the workspace");
        }
        if (Files.size(bundle) > MAX_BUNDLE_BYTES) {
            return CommandResult.rejected("The Git bundle is larger than the broker limit");
        }
        return new CommandResult(Base64.getEncoder().encodeToString(Files.readAllBytes(bundle)), stderr,
                0, false, true, shallowBoundary(gitDirectory));
    }

    /**
     * Bundles what the workspace is missing but lists every fetched ref. {@code git bundle} drops a ref
     * whose commit the receiver already has, which would leave that remote branch where it was.
     */
    private CommandResult updateBundle(Path gitDirectory, String stderr) throws IOException {
        List<String> missing = List.of("--branches", "--tags", "--remotes", "--not", "--glob=" + HAVE_REFS + "*");
        CommandResult refs = execute(tempGitCommand(gitDirectory, List.of("for-each-ref",
                "--format=%(objectname) %(refname)", "refs/heads", "refs/tags", "refs/remotes")),
                gitDirectory, safeGitEnvironment());
        CommandResult unseen = execute(tempGitCommand(gitDirectory,
                append(List.of("rev-list", "--objects", "--max-count=1"), missing)),
                gitDirectory, safeGitEnvironment());
        if (refs.exitCode() != 0 || refs.stdout().isBlank() || unseen.exitCode() != 0) {
            return CommandResult.rejected("Git refs could not be returned to the workspace");
        }
        List<String> prerequisites = List.of();
        byte[] pack = EMPTY_PACK;
        if (!unseen.stdout().isBlank()) {
            Path file = gitDirectory.resolve("remote.bundle");
            CommandResult bundled = execute(tempGitCommand(gitDirectory,
                    append(List.of("bundle", "create", file.toString()), missing)),
                    gitDirectory, safeGitEnvironment());
            if (bundled.exitCode() != 0) {
                return CommandResult.rejected("Git refs could not be returned to the workspace");
            }
            if (Files.size(file) > MAX_BUNDLE_BYTES) {
                return CommandResult.rejected("The Git bundle is larger than the broker limit");
            }
            byte[] bytes = Files.readAllBytes(file);
            int end = 0;
            while (end + 1 < bytes.length && !(bytes[end] == '\n' && bytes[end + 1] == '\n')) {
                end++;
            }
            prerequisites = new String(bytes, 0, end, StandardCharsets.UTF_8).lines()
                    .filter(line -> line.startsWith("-"))
                    .toList();
            pack = Arrays.copyOfRange(bytes, end + 2, bytes.length);
        }
        StringBuilder header = new StringBuilder("# v2 git bundle\n");
        prerequisites.forEach(line -> header.append(line).append('\n'));
        header.append(refs.stdout().strip()).append("\n\n");
        ByteArrayOutputStream bundle = new ByteArrayOutputStream();
        bundle.writeBytes(header.toString().getBytes(StandardCharsets.UTF_8));
        bundle.writeBytes(pack);
        return new CommandResult(Base64.getEncoder().encodeToString(bundle.toByteArray()), stderr,
                0, false, true, List.of());
    }

    private Path createBareRepository(String remote) throws IOException {
        Path directory = Files.createTempDirectory(privateConfigDirectory, "git-operation-");
        try {
            Files.createDirectories(directory.resolve("objects/info"));
            Files.createDirectories(directory.resolve("refs/heads"));
            Files.createDirectories(directory.resolve("refs/tags"));
            Files.writeString(directory.resolve("HEAD"), "ref: refs/heads/main\n", StandardCharsets.UTF_8);
            Files.writeString(directory.resolve("config"), "[core]\n"
                    + "\trepositoryformatversion = 0\n\tbare = true\n"
                    + "[remote \"origin\"]\n\turl = " + remote + "\n"
                    + "\tfetch = +refs/heads/*:refs/heads/*\n", StandardCharsets.UTF_8);
            return directory;
        } catch (IOException | RuntimeException failure) {
            removeTree(directory);
            throw failure;
        }
    }

    private void borrowObjects(Path sourceGitDirectory, Path targetGitDirectory) throws IOException {
        Path objects = sourceGitDirectory.resolve("objects");
        if (Files.isSymbolicLink(objects) || !Files.isDirectory(objects)) {
            throw new IllegalArgumentException("The repository object store is not a regular workspace directory");
        }
        Path workspace = confinement.getWorkspacePath().toRealPath();
        Path realObjects = objects.toRealPath();
        if (!realObjects.startsWith(workspace)) {
            throw new IllegalArgumentException("The repository object store must remain inside the workspace");
        }
        validateObjectAlternates(realObjects, workspace, new HashSet<>());
        Files.writeString(targetGitDirectory.resolve("objects/info/alternates"), realObjects + "\n",
                StandardCharsets.UTF_8);
    }

    /** Offers the workspace's tips to the negotiation, so the remote sends only what is missing. */
    private void declareHaves(Path sourceGitDirectory, Path targetGitDirectory) throws IOException {
        Map<String, String> refs = new LinkedHashMap<>();
        Path packedRefs = sourceGitDirectory.resolve("packed-refs");
        if (Files.isRegularFile(packedRefs, LinkOption.NOFOLLOW_LINKS)) {
            readSmallFile(packedRefs, MAX_PACKED_REFS_BYTES).lines()
                    .map(line -> line.strip().split("\\s+", 2))
                    .filter(fields -> fields.length == 2)
                    .forEach(fields -> refs.put(fields[1], fields[0]));
        }
        Path loose = sourceGitDirectory.resolve("refs");
        if (Files.isDirectory(loose, LinkOption.NOFOLLOW_LINKS)
                && loose.toRealPath().startsWith(confinement.getWorkspacePath().toRealPath())) {
            try (var paths = Files.walk(loose)) {
                for (Path path : paths.filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                        .limit(MAX_PUSH_REFS).toList()) {
                    refs.put("refs/" + loose.relativize(path), readSmallFile(path, MAX_GIT_METADATA_FILE_BYTES).strip());
                }
            }
        }
        Path head = sourceGitDirectory.resolve("HEAD");
        if (Files.isRegularFile(head, LinkOption.NOFOLLOW_LINKS)) {
            refs.put("HEAD", readSmallFile(head, MAX_GIT_METADATA_FILE_BYTES).strip());
        }
        List<String> tips = refs.values().stream()
                .filter(value -> OBJECT_ID.matcher(value).matches())
                .distinct()
                .limit(MAX_PUSH_REFS)
                .toList();
        Path haves = Files.createDirectories(targetGitDirectory.resolve(HAVE_REFS));
        for (int i = 0; i < tips.size(); i++) {
            Files.writeString(haves.resolve(Integer.toString(i)), tips.get(i) + "\n", StandardCharsets.UTF_8);
        }
        List<String> boundary = shallowBoundary(sourceGitDirectory);
        if (!boundary.isEmpty()) {
            Files.write(targetGitDirectory.resolve("shallow"), boundary, StandardCharsets.US_ASCII);
        }
    }

    private void validateObjectAlternates(Path objects, Path workspace, Set<Path> visited) throws IOException {
        Path realObjects = objects.toRealPath();
        if (!realObjects.startsWith(workspace) || !Files.isDirectory(realObjects)) {
            throw new IllegalArgumentException("Git object alternates must remain inside the workspace");
        }
        if (!visited.add(realObjects)) {
            return;
        }
        if (visited.size() > MAX_OBJECT_ALTERNATES) {
            throw new IllegalArgumentException("The repository has too many Git object alternates");
        }
        Path info = realObjects.resolve("info");
        Path alternates = info.resolve("alternates");
        if (Files.isSymbolicLink(info)) {
            throw new IllegalArgumentException("The repository object info directory is invalid");
        }
        if (!Files.exists(alternates, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        if (Files.isSymbolicLink(alternates) || !Files.isRegularFile(alternates)) {
            throw new IllegalArgumentException("The repository object alternates file is invalid");
        }
        String contents = readSmallFile(alternates, MAX_GIT_METADATA_FILE_BYTES);
        try (BufferedReader lines = new BufferedReader(new StringReader(contents))) {
            String line;
            while ((line = lines.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                Path alternate = Path.of(line.strip());
                Path resolved = (alternate.isAbsolute() ? alternate : realObjects.resolve(alternate)).normalize();
                Path realAlternate = resolved.toRealPath();
                if (!realAlternate.startsWith(workspace)) {
                    throw new IllegalArgumentException("Git object alternates must remain inside the workspace");
                }
                validateObjectAlternates(realAlternate, workspace, visited);
            }
        }
    }

    private void copyPushRefs(Path sourceCommonDirectory, Path sourceHeadDirectory, Path targetGitDirectory)
            throws IOException {
        Path sourceRefs = sourceCommonDirectory.resolve("refs");
        Path workspace = confinement.getWorkspacePath().toRealPath();
        if (Files.isSymbolicLink(sourceRefs)
                || (Files.exists(sourceRefs) && !sourceRefs.toRealPath().startsWith(workspace))) {
            throw new IllegalArgumentException("The repository refs directory must stay inside the workspace");
        }
        int referenceCount = 0;
        for (String namespace : List.of("heads", "tags")) {
            Path from = sourceRefs.resolve(namespace);
            if (!Files.exists(from)) {
                continue;
            }
            if (Files.isSymbolicLink(from)) {
                throw new IllegalArgumentException("The repository contains a symbolic reference directory");
            }
            if (!from.toRealPath().startsWith(workspace)) {
                throw new IllegalArgumentException("The repository refs directory must stay inside the workspace");
            }
            try (var paths = Files.walk(from)) {
                Iterator<Path> iterator = paths.iterator();
                while (iterator.hasNext()) {
                    Path path = iterator.next();
                    if (++referenceCount > MAX_PUSH_REFS) {
                        throw new IllegalArgumentException("The repository has too many refs to push");
                    }
                    if (Files.isSymbolicLink(path)) {
                        throw new IllegalArgumentException("The repository contains a symbolic reference");
                    }
                    if (Files.isRegularFile(path)) {
                        String ref = "refs/" + sourceRefs.relativize(path).toString().replace('\\', '/');
                        copyReference(path, targetGitDirectory, ref);
                    }
                }
            }
        }
        Path packedRefs = sourceCommonDirectory.resolve("packed-refs");
        if (Files.isSymbolicLink(packedRefs)) {
            throw new IllegalArgumentException("The repository packed refs file cannot be a symbolic link");
        }
        if (Files.isRegularFile(packedRefs)) {
            String contents = readSmallFile(packedRefs, MAX_PACKED_REFS_BYTES);
            try (BufferedReader lines = new BufferedReader(new StringReader(contents))) {
                String line;
                while ((line = lines.readLine()) != null) {
                    if (++referenceCount > MAX_PUSH_REFS) {
                        throw new IllegalArgumentException("The repository has too many packed refs to push");
                    }
                    String[] fields = line.strip().split("\\s+", 2);
                    if (fields.length == 2 && isPushRef(fields[1])
                            && fields[0].matches("[a-fA-F0-9]{40}|[a-fA-F0-9]{64}")) {
                        Path refPath = targetGitDirectory.resolve(fields[1]);
                        if (!Files.exists(refPath)) {
                            Files.createDirectories(refPath.getParent());
                            Files.writeString(refPath, fields[0] + "\n", StandardCharsets.UTF_8);
                        }
                    }
                }
            }
        }
        Path sourceHead = sourceHeadDirectory.resolve("HEAD");
        if (Files.isRegularFile(sourceHead) && !Files.isSymbolicLink(sourceHead)) {
            String head = readSmallFile(sourceHead, MAX_GIT_METADATA_FILE_BYTES).strip();
            if (head.matches("ref: refs/heads/[A-Za-z0-9._/-]+") || head.matches("[a-fA-F0-9]{40}|[a-fA-F0-9]{64}")) {
                Files.writeString(targetGitDirectory.resolve("HEAD"), head + "\n", StandardCharsets.UTF_8);
            }
        }
    }

    private void copyReference(Path source, Path targetGitDirectory, String ref) throws IOException {
        if (!isPushRef(ref) || !Files.isRegularFile(source)) {
            throw new IllegalArgumentException("The repository contains an invalid reference");
        }
        String value = readSmallFile(source, MAX_GIT_METADATA_FILE_BYTES).strip();
        if (!value.matches("[a-fA-F0-9]{40}|[a-fA-F0-9]{64}")
                && !value.matches("ref: refs/(heads|tags)/[A-Za-z0-9._/-]+")) {
            throw new IllegalArgumentException("The repository contains an invalid reference value");
        }
        Path destination = targetGitDirectory.resolve(ref).normalize();
        if (!destination.startsWith(targetGitDirectory)) {
            throw new IllegalArgumentException("The repository reference escapes its Git directory");
        }
        Files.createDirectories(destination.getParent());
        Files.writeString(destination, value + "\n", StandardCharsets.UTF_8);
    }

    private List<String> pushArguments(List<String> request, Path temporaryGitDirectory) throws IOException {
        List<String> options = new ArrayList<>();
        List<String> refs = new ArrayList<>();
        boolean remoteSeen = false;
        for (int i = 1; i < request.size(); i++) {
            String arg = request.get(i);
            if (arg.equals("origin") || isGitHubUrl(arg)) {
                if (remoteSeen) {
                    throw new IllegalArgumentException("Only one GitHub remote is allowed per push");
                }
                remoteSeen = true;
            } else if (arg.startsWith("-")) {
                options.add(arg);
            } else {
                refs.add(arg);
            }
        }
        if (refs.isEmpty() && !options.contains("--all") && !options.contains("--tags")
                && !options.contains("--mirror")) {
            String head = Files.readString(temporaryGitDirectory.resolve("HEAD"), StandardCharsets.UTF_8).strip();
            if (!head.startsWith("ref: refs/heads/")) {
                throw new IllegalArgumentException("A branch refspec is required when HEAD is detached");
            }
            refs.add("HEAD:" + head.substring("ref: ".length()));
        }
        List<String> result = new ArrayList<>(List.of("push"));
        result.addAll(options);
        result.add("origin");
        result.addAll(refs);
        return result;
    }

    private static List<String> append(List<String> first, List<String> rest) {
        List<String> values = new ArrayList<>(first);
        values.addAll(rest);
        return values;
    }

    private static boolean isPushRef(String ref) {
        return (ref.startsWith("refs/heads/") || ref.startsWith("refs/tags/"))
                && ref.matches("refs/(heads|tags)/[A-Za-z0-9._/-]+")
                && !ref.contains("..") && !ref.contains("//") && !ref.endsWith("/");
    }

    static void validateGh(List<String> args) {
        if (args.isEmpty()) {
            throw new IllegalArgumentException("A gh subcommand is required");
        }
        int commandIndex = 0;
        while (commandIndex < args.size()) {
            String arg = args.get(commandIndex);
            if (arg.equals("--repo") || arg.equals("-R")) {
                if (++commandIndex >= args.size() || !args.get(commandIndex).matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
                    throw new IllegalArgumentException("The broker accepts GitHub owner/repo values only");
                }
                commandIndex++;
            } else if (arg.startsWith("--repo=")) {
                if (!arg.substring("--repo=".length()).matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
                    throw new IllegalArgumentException("The broker accepts GitHub owner/repo values only");
                }
                commandIndex++;
            } else if (arg.equals("--hostname")) {
                if (++commandIndex >= args.size() || !args.get(commandIndex).equals("github.com")) {
                    throw new IllegalArgumentException("The broker only accepts github.com");
                }
                commandIndex++;
            } else if (arg.equals("--hostname=github.com")) {
                commandIndex++;
            } else if (arg.equals("--help") || arg.equals("--version")) {
                commandIndex++;
            } else if (arg.startsWith("-")) {
                throw new IllegalArgumentException(
                        "This top-level gh option is not available through the protected connection");
            } else {
                break;
            }
        }
        if (commandIndex == args.size()) {
            if (args.stream().anyMatch(arg -> arg.equals("--help") || arg.equals("--version"))) {
                return;
            }
            throw new IllegalArgumentException("A gh subcommand is required");
        }
        List<String> command = args.subList(commandIndex, args.size());
        String group = command.get(0);
        if (DENIED_GH_GROUPS.contains(group)) {
            throw new IllegalArgumentException("This gh command is not available through the protected connection");
        }
        if (group.equals("auth") && !(command.size() == 2 && command.get(1).equals("status"))) {
            throw new IllegalArgumentException("Only 'gh auth status' is available; token and login commands are blocked");
        }
        if (group.equals("api")) {
            validateApi(command);
        }
        for (int i = 0; i < args.size(); i++) {
            String arg = args.get(i);
            if (arg.equals("--hostname")) {
                if (++i >= args.size() || !args.get(i).equals("github.com")) {
                    throw new IllegalArgumentException("The broker only accepts github.com");
                }
            } else if (arg.startsWith("--hostname=")) {
                if (!arg.equals("--hostname=github.com")) {
                    throw new IllegalArgumentException("The broker only accepts github.com");
                }
            }
        }
    }

    private static void validateApi(List<String> args) {
        boolean endpointSeen = false;
        for (int i = 1; i < args.size(); i++) {
            String arg = args.get(i);
            if (arg.equals("-F") || arg.equals("--field")) {
                if (++i >= args.size()) {
                    throw new IllegalArgumentException("gh api field option is missing its value");
                }
                continue;
            }
            if (arg.startsWith("--field=")) {
                continue;
            }
            if (arg.startsWith("-F")) {
                continue;
            }
            if (arg.equals("--input")) {
                if (++i >= args.size()) {
                    throw new IllegalArgumentException("gh api input option is missing its file");
                }
                continue;
            }
            if (arg.startsWith("--input=")) {
                continue;
            }
            if (arg.startsWith("--")) {
                int equals = arg.indexOf('=');
                String option = equals < 0 ? arg : arg.substring(0, equals);
                if (List.of("--method", "--header", "--raw-field", "--cache", "--jq", "--template",
                        "--hostname", "--preview").contains(option)) {
                    if (equals < 0) {
                        if (++i >= args.size()) {
                            throw new IllegalArgumentException("gh api option is missing its value");
                        }
                    }
                    continue;
                }
                if (List.of("--paginate", "--slurp", "--include", "--silent", "--verbose", "--help").contains(option)) {
                    continue;
                }
                throw new IllegalArgumentException("This gh api option is not available through the protected connection");
            }
            if (arg.startsWith("-")) {
                if (List.of("-X", "-H", "-f", "-q", "-t").contains(arg)) {
                    if (++i >= args.size()) {
                        throw new IllegalArgumentException("gh api option is missing its value");
                    }
                    continue;
                }
                if (List.of("-h", "-p", "-i", "-s", "-v").contains(arg)) {
                    continue;
                }
                throw new IllegalArgumentException("This gh api option is not available through the protected connection");
            }
            if (!endpointSeen) {
                validateApiEndpoint(arg);
                endpointSeen = true;
            } else {
                throw new IllegalArgumentException("gh api accepts one relative endpoint");
            }
        }
    }

    private static void validateApiEndpoint(String endpoint) {
        if (endpoint.startsWith("//")) {
            throw new IllegalArgumentException("gh api endpoint must stay on the GitHub API host");
        }
        if (!endpoint.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) {
            return;
        }
        try {
            URI uri = new URI(endpoint);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || !"api.github.com".equalsIgnoreCase(uri.getHost())
                    || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                    || uri.getFragment() != null) {
                throw new IllegalArgumentException("gh api absolute endpoints must use https://api.github.com");
            }
        } catch (URISyntaxException failure) {
            throw new IllegalArgumentException("gh api endpoint is malformed");
        }
    }

    static List<Path> stageApiFiles(List<String> args, Path cwd, Path workspaceRoot, Path privateConfigDirectory)
            throws IOException {
        if (!args.get(0).equals("api")) {
            return List.of();
        }
        List<Path> staged = new ArrayList<>();
        long[] totalBytes = { 0 };
        try {
            for (int i = 1; i < args.size(); i++) {
                String arg = args.get(i);
                if (arg.equals("-F") || arg.equals("--field")) {
                    int valueIndex = ++i;
                    args.set(valueIndex, stageField(args.get(valueIndex), cwd, workspaceRoot,
                            privateConfigDirectory, totalBytes, staged));
                } else if (arg.startsWith("--field=")) {
                    args.set(i, "--field=" + stageField(arg.substring("--field=".length()), cwd, workspaceRoot,
                            privateConfigDirectory, totalBytes, staged));
                } else if (arg.startsWith("-F")) {
                    args.set(i, "-F" + stageField(arg.substring(2), cwd, workspaceRoot,
                            privateConfigDirectory, totalBytes, staged));
                } else if (arg.equals("--input")) {
                    args.set(++i, copyWorkspaceFile(cwd, args.get(i), workspaceRoot, privateConfigDirectory,
                            totalBytes, staged).toString());
                } else if (arg.startsWith("--input=")) {
                    args.set(i, "--input=" + copyWorkspaceFile(cwd, arg.substring("--input=".length()),
                            workspaceRoot, privateConfigDirectory, totalBytes, staged));
                }
            }
            return List.copyOf(staged);
        } catch (IOException | RuntimeException failure) {
            staged.forEach(GitHubCommandBroker::removeTree);
            throw failure;
        }
    }

    private static String stageField(String field, Path cwd, Path workspaceRoot, Path privateConfigDirectory,
            long[] totalBytes, List<Path> staged) throws IOException {
        int separator = field.indexOf('=');
        if (separator < 0) {
            return field;
        }
        String value = field.substring(separator + 1);
        if (!value.startsWith("@")) {
            return field;
        }
        Path stagedFile = copyWorkspaceFile(cwd, value.substring(1), workspaceRoot,
                privateConfigDirectory, totalBytes, staged);
        return field.substring(0, separator + 1) + "@" + stagedFile;
    }

    private static Path copyWorkspaceFile(Path cwd, String requestedFile, Path workspaceRoot,
            Path privateConfigDirectory, long[] totalBytes, List<Path> staged) throws IOException {
        if (requestedFile.isBlank()) {
            throw new IllegalArgumentException("gh api file input must name a workspace file");
        }
        Path workspace = workspaceRoot.toRealPath();
        Path requested = Path.of(requestedFile);
        Path source = (requested.isAbsolute() ? requested : cwd.resolve(requested)).normalize();
        if (!source.startsWith(workspace) || source.equals(workspace)) {
            throw new IllegalArgumentException("gh api file input must be inside the workspace");
        }
        Path relative = workspace.relativize(source);
        SeekableByteChannel input = openWorkspaceFile(workspace, relative);
        Path stagedFile = Files.createTempFile(privateConfigDirectory, "gh-api-input-", ".tmp");
        staged.add(stagedFile);
        Files.setPosixFilePermissions(stagedFile, PosixFilePermissions.fromString("rw-------"));
        long copied = 0;
        try (input;
                InputStream sourceBytes = Channels.newInputStream(input);
                OutputStream target = Files.newOutputStream(stagedFile, StandardOpenOption.WRITE,
                        StandardOpenOption.TRUNCATE_EXISTING)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = sourceBytes.read(buffer)) >= 0) {
                copied += read;
                totalBytes[0] += read;
                if (copied > MAX_API_FILE_BYTES || totalBytes[0] > MAX_API_FILES_BYTES) {
                    throw new IllegalArgumentException("gh api workspace file inputs exceed the broker limit");
                }
                target.write(buffer, 0, read);
            }
        } catch (IOException | RuntimeException failure) {
            removeTree(stagedFile);
            staged.remove(stagedFile);
            throw failure;
        }
        return stagedFile;
    }

    private static SeekableByteChannel openWorkspaceFile(Path workspace, Path relative) throws IOException {
        List<SecureDirectoryStream<Path>> opened = new ArrayList<>();
        try (DirectoryStream<Path> root = Files.newDirectoryStream(workspace)) {
            if (!(root instanceof SecureDirectoryStream<?> secureRoot)) {
                throw new IllegalArgumentException("Secure workspace file access is unavailable");
            }
            @SuppressWarnings("unchecked")
            SecureDirectoryStream<Path> current = (SecureDirectoryStream<Path>) secureRoot;
            for (int i = 0; i < relative.getNameCount() - 1; i++) {
                SecureDirectoryStream<Path> next = current.newDirectoryStream(relative.getName(i), LinkOption.NOFOLLOW_LINKS);
                opened.add(next);
                current = next;
            }
            Path name = relative.getFileName();
            BasicFileAttributeView view = current.getFileAttributeView(name, BasicFileAttributeView.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (view == null) {
                throw new IllegalArgumentException("gh api input is not a regular workspace file");
            }
            BasicFileAttributes attributes = view.readAttributes();
            if (!attributes.isRegularFile() || attributes.size() > MAX_API_FILE_BYTES) {
                throw new IllegalArgumentException("gh api input is not a regular workspace file within the broker limit");
            }
            Set<OpenOption> options = Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
            return current.newByteChannel(name, options);
        } finally {
            for (int i = opened.size() - 1; i >= 0; i--) {
                opened.get(i).close();
            }
        }
    }

    private void validateGit(List<String> args, Path cwd) {
        if (args.isEmpty()) {
            throw new IllegalArgumentException("A Git subcommand is required");
        }
        String subcommand = args.get(0);
        if (!List.of("clone", "fetch", "pull", "push", "ls-remote").contains(subcommand)) {
            throw new IllegalArgumentException("Only clone, fetch, pull, push and ls-remote use the GitHub broker");
        }
        for (String arg : args) {
            if (arg.equals("-c") || arg.startsWith("-c") || arg.equals("--config-env")
                    || arg.startsWith("--config-env=") || arg.equals("--exec-path")
                    || arg.startsWith("--exec-path=") || arg.startsWith("--upload-pack=")
                    || arg.startsWith("--receive-pack=") || arg.equals("--template")
                    || arg.startsWith("--template=")) {
                throw new IllegalArgumentException("Git configuration and executable overrides are blocked");
            }
        }
        if (subcommand.equals("clone")) {
            validateClone(args, cwd);
            return;
        }
        if (!subcommand.equals("ls-remote") || args.stream().noneMatch(GitHubCommandBroker::isGitHubUrl)) {
            repositoryInfo(cwd).orElseThrow(
                    () -> new IllegalArgumentException("The GitHub broker requires a repository inside the workspace"));
        }
        requestedRemote(args, cwd);
        boolean remoteSeen = false;
        for (int i = 1; i < args.size(); i++) {
            String arg = args.get(i);
            if (arg.equals("origin") || isGitHubUrl(arg)) {
                if (remoteSeen) {
                    throw new IllegalArgumentException("Only one GitHub remote is allowed per operation");
                }
                remoteSeen = true;
                continue;
            }
            if (arg.startsWith("-")) {
                validateGitOption(subcommand, arg);
                if (arg.equals("--depth")) {
                    if (++i >= args.size() || !validDepth(args.get(i))) {
                        throw new IllegalArgumentException("Git depth must be a positive integer");
                    }
                } else if (arg.startsWith("--depth=")
                        && !validDepth(arg.substring("--depth=".length()))) {
                    throw new IllegalArgumentException("Git depth must be a positive integer");
                }
                continue;
            }
            if (!SAFE_REF.matcher(arg).matches()) {
                throw new IllegalArgumentException("The Git ref is not valid");
            }
        }
    }

    private static void validateGitOption(String subcommand, String option) {
        boolean allowed = switch (subcommand) {
            case "fetch" -> List.of("--prune", "-p", "--tags", "--no-tags", "--quiet", "-q", "--verbose", "-v",
                    "--depth", "--force", "-f").contains(option) || option.startsWith("--depth=");
            case "pull" -> false;
            case "push" -> List.of("--all", "--tags", "--mirror", "--set-upstream", "-u", "--force", "-f",
                    "--delete", "-d", "--follow-tags", "--atomic", "--dry-run", "-n", "--quiet", "-q",
                    "--verbose", "-v", "--porcelain").contains(option)
                    || option.startsWith("--force-with-lease=");
            case "ls-remote" -> List.of("--heads", "-h", "--tags", "-t", "--refs", "--symref", "--quiet",
                    "-q", "--exit-code").contains(option);
            default -> false;
        };
        if (!allowed) {
            throw new IllegalArgumentException("This Git option is not available through the broker");
        }
    }

    private static boolean validDepth(String value) {
        return SAFE_DEPTH.matcher(value).matches() && Integer.parseInt(value) > 0;
    }

    private void validateClone(List<String> args, Path cwd) {
        int remoteIndex = cloneRemoteIndex(args);
        if (remoteIndex < 0 || remoteIndex >= args.size() || !isGitHubUrl(args.get(remoteIndex))) {
            throw new IllegalArgumentException("Git clone only accepts an HTTPS repository on github.com");
        }
        if (remoteIndex + 1 < args.size()) {
            String destination = args.get(remoteIndex + 1);
            if (destination.startsWith("-")) {
                throw new IllegalArgumentException("The clone destination is invalid");
            }
            Path resolved = confinement.resolveCanonical(cwd.resolve(destination).toString());
            if (resolved == null || !resolved.startsWith(confinement.getWorkspacePath())) {
                throw new IllegalArgumentException("The clone destination must stay inside the workspace");
            }
            if (remoteIndex + 2 < args.size()) {
                throw new IllegalArgumentException("Unexpected arguments after the clone destination");
            }
        }
        for (int i = 1; i < args.size(); i++) {
            String arg = args.get(i);
            if (arg.equals("--depth")) {
                if (++i >= args.size() || !validDepth(args.get(i))) {
                    throw new IllegalArgumentException("Clone depth must be a positive integer");
                }
            } else if (arg.startsWith("--depth=")) {
                if (!validDepth(arg.substring("--depth=".length()))) {
                    throw new IllegalArgumentException("Clone depth must be a positive integer");
                }
            } else if (arg.equals("--branch") || arg.equals("-b")) {
                if (++i >= args.size() || !SAFE_REF.matcher(args.get(i)).matches()) {
                    throw new IllegalArgumentException("Clone branch is not valid");
                }
            } else if (arg.startsWith("-") && !List.of("--single-branch", "--no-tags", "--quiet", "--verbose")
                    .contains(arg) && !arg.equals(args.get(remoteIndex))) {
                throw new IllegalArgumentException("This Git clone option is not available through the broker");
            }
        }
    }

    private int cloneRemoteIndex(List<String> args) {
        for (int i = 1; i < args.size(); i++) {
            String arg = args.get(i);
            if (arg.equals("--depth") || arg.equals("--branch") || arg.equals("-b")) {
                i++;
            } else if (!arg.startsWith("-")) {
                return i;
            }
        }
        return -1;
    }

    private Optional<RepositoryInfo> repositoryInfo(Path cwd) {
        Path workspace = confinement.getWorkspacePath();
        Path repository = cwd;
        while (repository != null && repository.startsWith(workspace)) {
            Path dotGit = repository.resolve(".git");
            Path gitDirectory = resolveGitDirectory(dotGit, workspace);
            if (gitDirectory != null) {
                Path commonDirectory = commonDirectory(gitDirectory, workspace);
                if (commonDirectory == null) {
                    return Optional.empty();
                }
                Path config = commonDirectory.resolve("config");
                if (Files.isSymbolicLink(config) || !Files.isRegularFile(config)) {
                    return Optional.empty();
                }
                try {
                    if (Files.size(config) > MAX_REPOSITORY_CONFIG_BYTES) {
                        return Optional.empty();
                    }
                    Config parsed = new Config();
                    parsed.fromText(readSmallFile(config, MAX_REPOSITORY_CONFIG_BYTES));
                    Optional<String> remote = originUrl(parsed);
                    Path objects = commonDirectory.resolve("objects");
                    if (remote.isEmpty() || Files.isSymbolicLink(objects) || !Files.isDirectory(objects)
                            || !objects.toRealPath().startsWith(workspace)) {
                        return Optional.empty();
                    }
                    return Optional.of(new RepositoryInfo(gitDirectory, commonDirectory, remote.get(), parsed));
                } catch (IOException | ConfigInvalidException failure) {
                    return Optional.empty();
                }
            }
            repository = repository.getParent();
        }
        return Optional.empty();
    }

    private static String readSmallFile(Path path, int limit) throws IOException {
        if (Files.isSymbolicLink(path)) {
            throw new IOException("Refusing to read a symbolic Git metadata file");
        }
        try (InputStream input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(limit + 1);
            if (bytes.length > limit) {
                throw new IOException("Git metadata file exceeds the broker limit");
            }
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static Path resolveGitDirectory(Path dotGit, Path workspace) {
        try {
            if (Files.isSymbolicLink(dotGit)) {
                return null;
            }
            Path gitDirectory;
            if (Files.isDirectory(dotGit)) {
                gitDirectory = dotGit.toRealPath();
            } else if (Files.isRegularFile(dotGit)) {
                String text = readSmallFile(dotGit, MAX_GIT_METADATA_FILE_BYTES).strip();
                if (!text.startsWith("gitdir: ")) {
                    return null;
                }
                Path value = Path.of(text.substring("gitdir: ".length()));
                gitDirectory = (value.isAbsolute() ? value : dotGit.getParent().resolve(value)).toRealPath();
            } else {
                return null;
            }
            return gitDirectory.startsWith(workspace) ? gitDirectory : null;
        } catch (IOException | RuntimeException failure) {
            return null;
        }
    }

    private static Path commonDirectory(Path gitDirectory, Path workspace) {
        Path common = gitDirectory.resolve("commondir");
        if (!Files.exists(common, LinkOption.NOFOLLOW_LINKS)) {
            return gitDirectory;
        }
        try {
            if (Files.isSymbolicLink(common) || !Files.isRegularFile(common)) {
                return null;
            }
            String text = readSmallFile(common, MAX_GIT_METADATA_FILE_BYTES).strip();
            if (text.isEmpty()) {
                return null;
            }
            Path value = Path.of(text);
            Path resolved = (value.isAbsolute() ? value : gitDirectory.resolve(value)).toRealPath();
            return resolved.startsWith(workspace) ? resolved : null;
        } catch (IOException | RuntimeException failure) {
            return null;
        }
    }

    private Optional<String> requestedRemote(List<String> args, Path cwd) {
        for (int i = 1; i < args.size(); i++) {
            String arg = args.get(i);
            if (isGitHubUrl(arg)) {
                return Optional.of(arg);
            }
            if (arg.equals("origin")) {
                return repositoryInfo(cwd).map(RepositoryInfo::remoteUrl);
            }
        }
        return repositoryInfo(cwd).map(RepositoryInfo::remoteUrl);
    }

    private static Optional<String> originUrl(Config config) {
        String[] urls = config.getStringList("remote", "origin", "url");
        String[] pushUrls = config.getStringList("remote", "origin", "pushurl");
        if (urls.length != 1 || !isGitHubUrl(urls[0])
                || java.util.Arrays.stream(pushUrls).anyMatch(url -> !url.equals(urls[0]))) {
            return Optional.empty();
        }
        return Optional.of(urls[0]);
    }

    private String pullBranch(List<String> args, Path cwd) {
        String explicit = null;
        if (args.size() > 1) {
            if (args.size() == 2 && args.get(1).equals("origin")) {
                explicit = null;
            } else if (args.size() == 2) {
                explicit = args.get(1);
            } else if (args.size() == 3 && args.get(1).equals("origin")) {
                explicit = args.get(2);
            } else {
                throw new IllegalArgumentException("Use 'git pull [origin] [branch]' through the GitHub broker");
            }
        }
        if (explicit != null) {
            if (!SAFE_REF.matcher(explicit).matches() || explicit.startsWith("-") || explicit.contains(":")) {
                throw new IllegalArgumentException("The pull branch is not valid");
            }
            return explicit;
        }
        RepositoryInfo repository = repositoryInfo(cwd).orElseThrow(
                () -> new IllegalArgumentException("The GitHub broker requires a repository inside the workspace"));
        try {
            String head = Files.readString(repository.gitDirectory().resolve("HEAD"), StandardCharsets.UTF_8).strip();
            if (!head.startsWith("ref: refs/heads/")) {
                throw new IllegalArgumentException("A branch must be checked out before pulling");
            }
            String branch = head.substring("ref: refs/heads/".length());
            String remote = repository.config().getString("branch", branch, "remote");
            String merge = repository.config().getString("branch", branch, "merge");
            if (!"origin".equals(remote) || merge == null || !merge.startsWith("refs/heads/")) {
                throw new IllegalArgumentException("The current branch does not track origin");
            }
            String tracked = merge.substring("refs/heads/".length());
            if (!SAFE_REF.matcher(tracked).matches() || tracked.contains(":")) {
                throw new IllegalArgumentException("The tracked branch is not valid");
            }
            return tracked;
        } catch (IOException failure) {
            throw new IllegalArgumentException("The current branch could not be checked");
        }
    }

    private Path confinedDirectory(String requested) {
        Path resolved = confinement.resolveCanonical(requested);
        if (resolved == null || !resolved.startsWith(confinement.getWorkspacePath()) || !Files.isDirectory(resolved)) {
            throw new IllegalArgumentException("The command directory must be inside the workspace");
        }
        return resolved;
    }

    static boolean isGitHubUrl(String value) {
        return value.matches("https://github\\.com/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(?:\\.git)?");
    }

    static void validateLocalFiles(List<String> args, Path cwd, Path workspaceRoot) throws IOException {
        Path workspace = workspaceRoot.toRealPath();
        for (String argument : args) {
            for (String candidate : fileCandidates(argument)) {
                if (candidate.isBlank() || candidate.equals("-")) {
                    continue;
                }
                if (candidate.startsWith("file:")) {
                    throw new IllegalArgumentException("GitHub CLI file inputs must come from the workspace");
                }
                if (candidate.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) {
                    continue;
                }
                Path path;
                try {
                    path = Path.of(candidate);
                } catch (RuntimeException invalidPath) {
                    throw new IllegalArgumentException("GitHub CLI file input is invalid");
                }
                Path resolved = (path.isAbsolute() ? path : cwd.resolve(path)).normalize();
                if (!resolved.startsWith(workspace)) {
                    throw new IllegalArgumentException("GitHub CLI file inputs must stay inside the workspace");
                }
                if (Files.exists(resolved, LinkOption.NOFOLLOW_LINKS) && !resolved.toRealPath().startsWith(workspace)) {
                    throw new IllegalArgumentException("GitHub CLI file inputs must stay inside the workspace");
                }
            }
        }
    }

    private static List<String> fileCandidates(String argument) {
        List<String> candidates = new ArrayList<>();
        candidates.add(argument);
        int separator = argument.indexOf('=');
        if (separator >= 0 && separator + 1 < argument.length()) {
            candidates.add(argument.substring(separator + 1));
        }
        for (String value : List.copyOf(candidates)) {
            if (value.startsWith("@")) {
                candidates.add(value.substring(1));
            }
        }
        return candidates;
    }

    /** Decodes the client's base64 NUL-delimited current directory and argv. */
    static Request decode(byte[] request) {
        if (request == null || request.length == 0 || request.length > MAX_REQUEST_BYTES) {
            throw new IllegalArgumentException("The GitHub command request is empty or too large");
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(request);
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException("The GitHub command request is malformed");
        }
        if (decoded.length == 0 || decoded[decoded.length - 1] != 0) {
            throw new IllegalArgumentException("The GitHub command request is malformed");
        }
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(decoded)).toString();
        } catch (CharacterCodingException failure) {
            throw new IllegalArgumentException("The GitHub command request is not UTF-8");
        }
        String[] fields = text.substring(0, text.length() - 1).split("\u0000", -1);
        if (fields.length < 2 || fields.length > MAX_ARGUMENTS + 1 || fields[0].isBlank()) {
            throw new IllegalArgumentException("The GitHub command request has an invalid argument list");
        }
        List<String> args = new ArrayList<>();
        for (int i = 1; i < fields.length; i++) {
            if (fields[i].length() > MAX_ARGUMENT_CHARS || fields[i].isEmpty()) {
                throw new IllegalArgumentException("A GitHub command argument is empty or too long");
            }
            args.add(fields[i]);
        }
        return new Request(fields[0], List.copyOf(args));
    }

    static byte[] readLimited(InputStream input, int limit) {
        try (input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int remaining = limit;
            int read;
            while ((read = input.read(buffer)) >= 0) {
                int kept = Math.min(remaining, read);
                if (kept > 0) {
                    output.write(buffer, 0, kept);
                    remaining -= kept;
                }
            }
            return output.toByteArray();
        } catch (IOException failure) {
            return new byte[0];
        }
    }

    static String gitBundleClientScript() {
        return "#!/bin/sh\nset -eu\n"
                + "operation=$1; shift\n"
                + "tmp=$(mktemp -d) || exit 1\n"
                + "trap 'rm -rf \"$tmp\"' EXIT HUP INT TERM\n"
                + "cat > \"$tmp/remote.bundle\" || exit 1\n"
                + "case \"$operation\" in\n"
                + "  clone)\n"
                + "    remote=$1; destination=$2; branch=$3; quiet=$4; verbose=$5; shallow=${6-}\n"
                + "    set -- clone\n"
                + "    [ -n \"$branch\" ] && set -- \"$@\" --branch \"$branch\"\n"
                + "    [ -n \"$quiet\" ] && set -- \"$@\" --quiet\n"
                + "    [ -n \"$verbose\" ] && set -- \"$@\" --verbose\n"
                + SEED_SHALLOW_TEMPLATE
                + "    set -- \"$@\" \"$tmp/remote.bundle\" \"$destination\"\n"
                + "    /usr/bin/git \"$@\" || exit $?\n"
                + "    /usr/bin/git -C \"$destination\" remote set-url origin \"$remote\"\n"
                + "    ;;\n"
                + "  fetch)\n"
                + "    merge=$1\n"
                + "    /usr/bin/git fetch \"$tmp/remote.bundle\" '+refs/heads/*:refs/remotes/origin/*' '+refs/tags/*:refs/tags/*' '+refs/remotes/*:refs/remotes/*' || exit $?\n"
                + "    if [ \"$merge\" = 1 ]; then /usr/bin/git merge FETCH_HEAD; fi\n"
                + "    ;;\n"
                + "  *) echo 'unsupported broker bundle operation' >&2; exit 2 ;;\n"
                + "esac\n";
    }

    static String clientScript(String tool) {
        return clientScript(tool, "unset GH_TOKEN; exec /usr/bin/git \"$@\"", null);
    }

    static String clientScript(String tool, String gitFallback) {
        return clientScript(tool, gitFallback, null);
    }

    static String clientScript(String tool, String gitFallback, String bundleFallback) {
        String route = tool.equals("gh") ? "/gh" : "/git";
        String dispatch = tool.equals("git") ? CHANGE_DIRECTORY_FOR_NETWORK_COMMANDS
                + "case \"${1-}\" in\n"
                + "  clone) clone=1 ;;\n"
                + "  push|ls-remote) ;;\n"
                + "  fetch) fetch=1 ;;\n"
                + "  pull) broker=1; fetch=1 ;;\n"
                + "  *) " + gitFallback + " ;;\n"
                + "esac\n" : "";
        String afterClone = tool.equals("git") ? "if [ \"${clone-}\" = 1 ]; then\n"
                + "  remote=; destination=; branch=; quiet=; verbose=\n"
                + "  while [ $# -gt 0 ]; do\n"
                + "    case \"$1\" in\n"
                + "      clone) shift ;;\n"
                + "      --branch|-b) branch=$2; shift 2 ;;\n"
                + "      --depth) shift 2 ;;\n"
                + "      --quiet) quiet=1; shift ;;\n"
                + "      --verbose) verbose=1; shift ;;\n"
                + "      -*) shift ;;\n"
                + "      *) if [ -z \"$remote\" ]; then remote=$1; else destination=$1; fi; shift ;;\n"
                + "    esac\n"
                + "  done\n"
                + "  [ -n \"$destination\" ] || destination=${remote##*/}\n"
                + "  destination=${destination%.git}\n"
                + "  bundle=$(awk 'tolower($1)==\"x-qlawkus-git-bundle:\" {gsub(\"\\\\r\", \"\", $2); value=$2} END {print value}' \"$tmp/headers\")\n"
                + "  [ \"$bundle\" = true ] || { cat \"$tmp/body\" >&2; exit 1; }\n"
                + "  umask \"$caller_umask\"\n"
                + "  shallow=$(awk 'tolower($1)==\"x-qlawkus-git-shallow:\" {gsub(\"\\\\r\", \"\", $2); value=$2} END {print value}' \"$tmp/headers\")\n"
                + (bundleFallback == null
                        ? "  unset GH_TOKEN\n"
                                + "  set -- clone\n"
                                + "  [ -n \"$branch\" ] && set -- \"$@\" --branch \"$branch\"\n"
                                + "  [ -n \"$quiet\" ] && set -- \"$@\" --quiet\n"
                                + "  [ -n \"$verbose\" ] && set -- \"$@\" --verbose\n"
                                + SEED_SHALLOW_TEMPLATE
                                + "  set -- \"$@\" \"$tmp/remote.bundle\" \"$destination\"\n"
                                + "  base64 -d \"$tmp/body\" > \"$tmp/remote.bundle\" || exit 1\n"
                                + "  /usr/bin/git \"$@\" || exit $?\n"
                                + "  /usr/bin/git -C \"$destination\" remote set-url origin \"$remote\" || exit $?\n"
                        : "  unset GH_TOKEN\n"
                                + "  set -- clone \"$remote\" \"$destination\" \"$branch\" \"$quiet\" \"$verbose\" \"$shallow\"\n"
                                + "  base64 -d \"$tmp/body\" | " + bundleFallback + "\n"
                                + "  exit $?\n")
                + "  exit 0\n"
                + "fi\n" : "";
        String after = tool.equals("git") ? "if [ \"${fetch-}\" = 1 ]; then\n"
                + "  bundle=$(awk 'tolower($1)==\"x-qlawkus-git-bundle:\" {gsub(\"\\\\r\", \"\", $2); value=$2} END {print value}' \"$tmp/headers\")\n"
                + "  [ \"$bundle\" = true ] || { cat \"$tmp/body\" >&2; exit 1; }\n"
                + "  umask \"$caller_umask\"\n"
                + (bundleFallback == null
                        ? "  base64 -d \"$tmp/body\" > \"$tmp/remote.bundle\" || exit 1\n"
                                + "  unset GH_TOKEN\n"
                                + "  /usr/bin/git fetch \"$tmp/remote.bundle\" '+refs/heads/*:refs/remotes/origin/*' '+refs/tags/*:refs/tags/*' '+refs/remotes/*:refs/remotes/*' || exit $?\n"
                                + "  if [ \"${broker-}\" = 1 ]; then /usr/bin/git merge FETCH_HEAD; exit $?; fi\n"
                        : "  unset GH_TOKEN\n"
                                + "  set -- fetch \"${broker-}\"\n"
                                + "  base64 -d \"$tmp/body\" | " + bundleFallback + "\n"
                                + "  exit $?\n")
                + "  exit 0\n"
                + "fi\n" : "";
        return "#!/bin/sh\nset -u\n" + dispatch
                + "base=${QLAWKUS_GITHUB_BROKER_URL:?GitHub connection is unavailable}\n"
                + "if [ -n \"${QLAWKUS_GITHUB_BROKER_CAPABILITY-}\" ]; then\n"
                + "  broker_key=$QLAWKUS_GITHUB_BROKER_CAPABILITY\n"
                + "else\n"
                + "  key_file=${QLAWKUS_GITHUB_BROKER_KEY_FILE:?GitHub broker authorization is unavailable}\n"
                + "  broker_key=$(cat \"$key_file\") || exit 1\n"
                + "fi\n"
                + "[ \"${#broker_key}\" -eq 43 ] || { echo 'GitHub broker authorization is invalid' >&2; exit 1; }\n"
                + "caller_umask=$(umask)\n"
                + "umask 077\n"
                + "tmp=$(mktemp -d) || exit 1\n"
                + "trap 'rm -rf \"$tmp\"' EXIT HUP INT TERM\n"
                + "printf 'Authorization: Bearer %s\\n' \"$broker_key\" > \"$tmp/auth-header\" || exit 1\n"
                + "unset broker_key\n"
                + "payload=$(printf '%s\\000' \"$PWD\" \"$@\" | base64 | tr -d '\\n') || exit 1\n"
                + "status=$(/usr/bin/curl --silent --show-error --output \"$tmp/body\" --dump-header \"$tmp/headers\" "
                + "--write-out '%{http_code}' --header 'Content-Type: application/octet-stream' "
                + "--header \"X-Qlawkus-Conversation-Token: ${QLAWKUS_CONVERSATION_TOKEN-}\" "
                + "--header \"@$tmp/auth-header\" "
                + "--data-binary \"$payload\" \"$base" + route + "\") || exit 1\n"
                + "if [ \"$status\" != 200 ]; then cat \"$tmp/body\" >&2; exit 1; fi\n"
                + "exit_code=$(awk 'tolower($1)==\"x-qlawkus-exit-code:\" {gsub(\"\\\\r\", \"\", $2); code=$2} END {print code}' \"$tmp/headers\")\n"
                + "stderr=$(awk 'tolower($1)==\"x-qlawkus-stderr:\" {gsub(\"\\\\r\", \"\", $2); text=$2} END {print text}' \"$tmp/headers\")\n"
                + "[ -n \"$stderr\" ] && printf '%s' \"$stderr\" | base64 -d >&2\n"
                + afterClone
                + after
                + "cat \"$tmp/body\"\n"
                + "case \"$exit_code\" in ''|*[!0-9]*) exit 1 ;; esac\n"
                + "exit \"$exit_code\"\n";
    }

    private static Optional<String> findExecutable(String name, String path) {
        for (String directory : path.split(Pattern.quote(System.getProperty("path.separator")))) {
            Path candidate = Path.of(directory).resolve(name);
            if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                try {
                    return Optional.of(candidate.toRealPath().toString());
                } catch (IOException ignored) {
                    return Optional.of(candidate.toAbsolutePath().normalize().toString());
                }
            }
        }
        return Optional.empty();
    }

    private static void ownerOnly(Path path) throws IOException {
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(OWNER_ONLY));
    }

    private static Path createPrivateDirectory(String prefix) throws IOException {
        return Files.createTempDirectory(prefix,
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(OWNER_ONLY)));
    }

    private static void shareWithGroup(Path path, int group) throws IOException {
        Files.setAttribute(path, "unix:gid", group, LinkOption.NOFOLLOW_LINKS);
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(OWNER_AND_GROUP));
    }

    private static void writeExecutable(Path path, String content, int group) throws IOException {
        if (Files.isSymbolicLink(path)) {
            throw new IOException("Refusing to overwrite a symbolic link");
        }
        Files.writeString(path, content, StandardCharsets.UTF_8);
        shareWithGroup(path, group);
    }

    @PreDestroy
    void cleanup() {
        runAs.clearGitHubWrapper();
        removeAgentCapability(agentCapabilityDirectory);
        clearBrokerCapability();
        removeTree(clientDirectory);
        removeTree(privateConfigDirectory);
    }

    private static void removeTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (var paths = Files.walk(root)) {
            paths.sorted(Comparator.comparingInt(Path::getNameCount).reversed())
                    .forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (IOException ignored) {
                            // A restart can leave only a disposable, credential-free temp directory.
                        }
                    });
        } catch (IOException ignored) {
            // The temporary clients contain no credential and are outside either user's home.
        }
    }

    private static final java.util.Set<String> DENIED_GH_GROUPS = java.util.Set.of(
            "alias", "config", "codespace", "extension");

    private record RepositoryInfo(Path gitDirectory, Path commonDirectory, String remoteUrl, Config config) {
    }

    public record Request(String workingDirectory, List<String> arguments) {
    }

    public record CommandResult(String stdout, String stderr, int exitCode, boolean rejected, boolean gitBundle,
            List<String> shallow) {
        public CommandResult(String stdout, String stderr, int exitCode, boolean rejected) {
            this(stdout, stderr, exitCode, rejected, false, List.of());
        }

        static CommandResult rejected(String message) {
            return new CommandResult("", message + System.lineSeparator(), 1, true, false, List.of());
        }
    }
}
