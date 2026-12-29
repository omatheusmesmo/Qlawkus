package dev.omatheusmesmo.qlawkus.tool.shell;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import io.quarkus.logging.Log;

/**
 * The one place that decides how a process the agent starts for the model is launched. When
 * {@code qlawkus.shell.run-as} is set, every such process (shell commands and their probe,
 * interactive sessions, skill scripts through the shell tool, stdio MCP servers) is started as
 * {@code sudo -n -u <user> /usr/bin/env -i NAME=VALUE ... <command>}: {@code sudo} changes the user,
 * {@code env -i} clears whatever environment reached it, and the only variables the command gets are
 * the ones this class names. Nothing of the agent's own environment is ever read into the command line,
 * and the environment of the {@code sudo} process itself is built from the same scrubbed map.
 *
 * <p>
 * The launcher never falls back: it either returns a command line that goes through {@code sudo}, or
 * it throws {@link LauncherException}, or {@code sudo} itself fails when the command runs. The caller
 * never runs the command as the agent instead.
 *
 * <p>
 * Ending a process tree is part of the same contract. The processes belong to another user, so the
 * agent cannot signal them and cannot even signal {@code sudo}, which runs as root. The members of the
 * tree are therefore killed by running {@code kill} as the run-as user through {@code sudo}, and the
 * {@code sudo} process ends because its command did.
 */
@ApplicationScoped
public class RunAsLauncher {

    public static final String SUDO_PATH = "/usr/bin/sudo";

    public static final String SHELL = "/bin/sh";

    static final String ENV = "/usr/bin/env";

    static final String DEFAULT_PATH = "/usr/local/bin:/usr/bin:/bin";

    static final String TEMP_DIRECTORY = "/tmp";

    private static final Pattern BROKER_KEY_FILE = Pattern
            .compile(Pattern.quote(TEMP_DIRECTORY) + "/qlawkus-gh-auth-[A-Za-z0-9]{10}/key");

    private static final Pattern USER_NAME = Pattern.compile("[a-z_][a-z0-9_-]{0,31}");

    private static final Pattern VARIABLE_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private static final Pattern SAFE_VALUE = Pattern.compile("[A-Za-z0-9_.@:+/-]{1,64}");

    private static final Pattern SAFE_PATH = Pattern.compile("/[A-Za-z0-9_./+-]*(:/[A-Za-z0-9_./+-]*)*");

    private static final Pattern ABSOLUTE_DIRECTORY = Pattern.compile("/[A-Za-z0-9_./+-]*");

    private static final Set<String> LOCALE_NAMES = Set.of("LANG", "LANGUAGE", "LC_ALL", "LC_CTYPE", "LC_NUMERIC",
            "LC_TIME", "LC_COLLATE", "LC_MONETARY", "LC_MESSAGES", "LC_PAPER", "LC_NAME", "LC_ADDRESS",
            "LC_TELEPHONE", "LC_MEASUREMENT", "LC_IDENTIFICATION");

    private static final Set<String> PLAIN_OVERRIDES = Set.of("TERM");

    private static final String PRELUDE = "while :; do IFS= read -r line || exit 1; [ -n \"$line\" ] || break; "
            + "value=$(printf '%bx' \"${line#*=}\"); export \"${line%%=*}=${value%x}\"; done; "
            + "exec /usr/bin/env -u PWD -u OLDPWD -u SHLVL -u _ \"$@\"";

    private static final int KILL_ROUNDS = 4;

    private static final long LAUNCH_WAIT_SECONDS = 10;

    private static final long PREPARATION_WAIT_SECONDS = 60;

    private static final List<String> USER_BIN_SUFFIXES = List.of(
            ".local/share/mise/shims",
            ".local/bin",
            ".npm-global/bin");

    private final Optional<String> user;

    private final String agentUser;

    private final String sudo;

    private final Map<String, String> agentEnvironment;

    private final Function<String, Optional<String>> homeOf;

    private volatile CompletableFuture<Void> preparation = CompletableFuture.completedFuture(null);

    private final Set<Thread> preparing = ConcurrentHashMap.newKeySet();

    private volatile Path trustedWorkspace;

    private volatile Path githubBinDirectory;

    private volatile Path githubHooksDirectory;

    private volatile String githubBrokerUrl;

    private volatile Path githubBrokerKeyFile;

    private volatile Optional<String> gitAuthorName = Optional.empty();

    private volatile Optional<String> gitAuthorEmail = Optional.empty();

    private final Map<String, String> added = new ConcurrentHashMap<>();

    private volatile Optional<CommandProxy> proxy = Optional.empty();

    @Inject
    public RunAsLauncher(ShellConfig config) {
        this(config.runAs().map(String::strip), System.getProperty("user.name", ""), SUDO_PATH, System.getenv(),
                RunAsLauncher::homeFromPasswd);
    }

    /**
     * Builds a launcher over an explicit {@code sudo} path, agent environment and home lookup, for a
     * caller that composes one itself (a test with a stand-in {@code sudo}). The injected launcher is the
     * one built from configuration.
     */
    public RunAsLauncher(Optional<String> user, String agentUser, String sudo, Map<String, String> agentEnvironment,
            Function<String, Optional<String>> homeOf) {
        this.user = user;
        this.agentUser = agentUser == null ? "" : agentUser;
        this.sudo = sudo;
        this.agentEnvironment = Map.copyOf(agentEnvironment);
        this.homeOf = homeOf;
        user.ifPresent(name -> validate(name, this.agentUser));
    }

    /**
     * A launcher that is off: commands are started as they always were.
     */
    public static RunAsLauncher disabled() {
        return new RunAsLauncher(Optional.empty(), "", SUDO_PATH, Map.of(), name -> Optional.empty());
    }

    public boolean enabled() {
        return user.isPresent();
    }

    public String user() {
        return user.orElseThrow(() -> new IllegalStateException("run-as is not enabled"));
    }

    /**
     * The {@code PATH} the configured run-as user's commands get, with user-space binary directories
     * resolved from that principal's home directory prepended before the base system {@code PATH}.
     */
    public String path() {
        return path(user());
    }

    /**
     * The {@code PATH} a specific principal's commands get: {@code <home>/.local/share/mise/shims},
     * {@code <home>/.local/bin}, and {@code <home>/.npm-global/bin} resolved from {@link #home(String)},
     * followed by the agent's {@code PATH} when it is made of plain absolute directories (otherwise a
     * fixed default).
     */
    public String path(String principalUser) {
        validate(principalUser, agentUser);
        String userHome = normalizeHome(home(principalUser));
        Set<String> directories = new LinkedHashSet<>();
        Path bin = githubBinDirectory;
        if (bin != null) {
            directories.add(bin.toString());
        }
        for (String suffix : USER_BIN_SUFFIXES) {
            directories.add((userHome.equals("/") ? "" : userHome) + "/" + suffix);
        }
        String candidate = agentEnvironment.get("PATH");
        String basePath = candidate != null && SAFE_PATH.matcher(candidate).matches() ? candidate : DEFAULT_PATH;
        for (String directory : basePath.split(":")) {
            if (!directory.isEmpty()) {
                directories.add(directory);
            }
        }
        return String.join(":", directories);
    }

    /**
     * Runs {@code work} on a thread of its own and holds back every command until it finishes, so the boot
     * does not wait for the run-as user and no command runs before it is ready. When {@code work} throws,
     * every command is refused with that reason until the next start. Called again, commands wait for all of it.
     */
    public synchronized void prepareInBackground(Runnable work) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        preparation = CompletableFuture.allOf(preparation, done);
        Thread thread = Thread.ofVirtual().name("run-as-preparation").unstarted(() -> {
            try {
                work.run();
                done.complete(null);
            } catch (RuntimeException | Error failure) {
                Log.errorf("Run-as startup checks failed, every command is refused until the next start: %s",
                        failure.getMessage());
                done.completeExceptionally(failure);
            }
        });
        preparing.add(thread);
        thread.start();
    }

    /** Waits for the work of {@link #prepareInBackground}, except on the thread that does it. */
    void awaitPreparation() {
        CompletableFuture<Void> pending = preparation;
        if (preparing.contains(Thread.currentThread())) {
            return;
        }
        try {
            pending.get(PREPARATION_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException failure) {
            throw new LauncherException("the startup checks failed: " + failure.getCause().getMessage());
        } catch (TimeoutException unfinished) {
            throw new LauncherException("the startup checks are still running, try again in a moment");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new LauncherException("interrupted while waiting for the startup checks");
        }
    }

    /**
     * Adds tokenless GitHub command clients to the run-as environment. The directory is owned by the
     * application user and readable/executable by the run-as user; it contains no credential.
     */
    public void enableGitHubWrapper(Path bin, Path hooks, String brokerUrl, Path brokerKeyFile,
            Optional<String> authorName, Optional<String> authorEmail) {
        if (!enabled()) {
            throw new IllegalStateException("run-as is not enabled");
        }
        Path absoluteBin = bin.toAbsolutePath().normalize();
        Path absoluteHooks = hooks.toAbsolutePath().normalize();
        if (!brokerUrl.matches("http://127\\.0\\.0\\.1:[0-9]{1,5}/internal/github")) {
            throw new IllegalArgumentException("GitHub broker URL must use loopback HTTP");
        }
        Path absoluteKeyFile = brokerKeyFile.toAbsolutePath().normalize();
        if (!isBrokerKeyFile(absoluteKeyFile)) {
            throw new IllegalArgumentException("GitHub broker key file must be in its private temporary directory");
        }
        githubBinDirectory = absoluteBin;
        githubHooksDirectory = absoluteHooks;
        githubBrokerUrl = brokerUrl;
        githubBrokerKeyFile = absoluteKeyFile;
        gitAuthorName = cleanIdentity(authorName);
        gitAuthorEmail = cleanIdentity(authorEmail);
    }

    /**
     * Lets git in a command use the repositories in the workspace whoever owns them: one cloned before
     * commands ran as another user belongs to the agent, and git refuses it otherwise. This reaches
     * only the commands' environment, so the agent's own git keeps refusing what a command created.
     */
    public void trustWorkspace(Path workspace) {
        trustedWorkspace = workspace.toAbsolutePath().normalize();
    }

    /** Whether the run-as user can create files in {@code directory}. */
    public boolean canWrite(Path directory) {
        return !enabled() || answer(List.of(SHELL, "-c", "test -w \"$1\" && test -x \"$1\"", "sh",
                directory.toString())).isPresent();
    }

    /** The id of the run-as user's primary group, when the launcher can tell. */
    public OptionalInt groupId() {
        return answer(List.of("/usr/bin/id", "-g")).map(String::strip).filter(id -> id.matches("[0-9]{1,10}"))
                .map(id -> OptionalInt.of((int) Long.parseLong(id))).orElse(OptionalInt.empty());
    }

    private Optional<String> answer(List<String> argv) {
        try {
            Process process = builder(argv).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(LAUNCH_WAIT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return Optional.empty();
            }
            return process.exitValue() == 0
                    ? Optional.of(new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8))
                    : Optional.empty();
        } catch (IOException | LauncherException failure) {
            return Optional.empty();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /** Whether {@code file} is the capability in a directory the run-as user made for itself, and nothing else. */
    static boolean isBrokerKeyFile(Path file) {
        return BROKER_KEY_FILE.matcher(file.toString()).matches();
    }

    /** Removes broker clients from subsequent run-as environments. */
    public void clearGitHubWrapper() {
        githubBinDirectory = null;
        githubHooksDirectory = null;
        githubBrokerUrl = null;
        githubBrokerKeyFile = null;
        gitAuthorName = Optional.empty();
        gitAuthorEmail = Optional.empty();
    }

    /**
     * The environment a command gets: {@code PATH}, {@code HOME} and {@code USER} of the run-as user,
     * {@code SHELL}, {@code TMPDIR}, and the locale, {@code TZ} and {@code TERM} values of the agent when
     * they are plain names. Nothing else of the agent's environment is read.
     */
    public Map<String, String> environment() {
        return environment(Map.of());
    }

    /**
     * The base environment with plain overrides on top. Only {@code TERM} may be overridden: the result
     * becomes the environment of the launcher process and part of its command line, both readable by
     * other users, so a value that is a secret is never accepted here (see {@link #launch}).
     */
    public Map<String, String> environment(Map<String, String> overrides) {
        return environment(user(), overrides);
    }

    /**
     * Builds the scrubbed environment for a specific principal user, resolving {@code HOME} and
     * user-space {@code PATH} entries from that principal's home directory.
     */
    public Map<String, String> environment(String principalUser, Map<String, String> overrides) {
        validate(principalUser, agentUser);
        requirePlain(overrides);
        Map<String, String> environment = new TreeMap<>();
        environment.put("HOME", home(principalUser));
        environment.put("USER", principalUser);
        environment.put("SHELL", SHELL);
        environment.put("TMPDIR", TEMP_DIRECTORY);
        environment.put("PATH", path(principalUser));
        String brokerUrl = githubBrokerUrl;
        if (brokerUrl != null) {
            environment.put("QLAWKUS_GITHUB_BROKER_URL", brokerUrl);
        }
        Path brokerKeyFile = githubBrokerKeyFile;
        if (brokerKeyFile != null) {
            environment.put("QLAWKUS_GITHUB_BROKER_KEY_FILE", brokerKeyFile.toString());
        }
        Path hooks = githubHooksDirectory;
        putGitConfig(environment, trustedWorkspace, hooks);
        if (hooks != null) {
            gitAuthorName.ifPresent(value -> environment.put("GIT_AUTHOR_NAME", value));
            gitAuthorEmail.ifPresent(value -> environment.put("GIT_AUTHOR_EMAIL", value));
            gitAuthorName.ifPresent(value -> environment.put("GIT_COMMITTER_NAME", value));
            gitAuthorEmail.ifPresent(value -> environment.put("GIT_COMMITTER_EMAIL", value));
        }
        for (String variable : LOCALE_NAMES) {
            safeValue(variable).ifPresent(value -> environment.put(variable, value));
        }
        environment.putAll(added);
        safeValue("TZ").ifPresent(value -> environment.put("TZ", value));
        safeValue("TERM").ifPresent(value -> environment.put("TERM", value));
        overrides.forEach((variable, value) -> {
            requireVariable(variable, value);
            environment.put(variable, value);
        });
        return environment;
    }

    private static void putGitConfig(Map<String, String> environment, Path workspace, Path hooks) {
        List<Map.Entry<String, String>> settings = new ArrayList<>();
        if (workspace != null) {
            settings.add(Map.entry("safe.directory", workspace.toString()));
            settings.add(Map.entry("safe.directory", workspace + "/*"));
        }
        if (hooks != null) {
            settings.add(Map.entry("core.hooksPath", hooks.toString()));
        }
        for (int index = 0; index < settings.size(); index++) {
            environment.put("GIT_CONFIG_KEY_" + index, settings.get(index).getKey());
            environment.put("GIT_CONFIG_VALUE_" + index, settings.get(index).getValue());
        }
        if (!settings.isEmpty()) {
            environment.put("GIT_CONFIG_COUNT", Integer.toString(settings.size()));
        }
    }

    /** Gives every command started from now on one more variable. It goes on the command line, so never a real secret. */
    void addVariable(String variable, String value) {
        requireVariable(variable, value);
        added.put(variable, value);
    }

    /** Points every command started from now on at {@code commandProxy}. A command can still choose to go around it. */
    public void throughProxy(CommandProxy commandProxy) {
        commandProxy.variables().forEach(this::addVariable);
        proxy = Optional.of(commandProxy);
    }

    Optional<CommandProxy> proxy() {
        return proxy;
    }

    /**
     * The command line that runs {@code argv} as the run-as user, or {@code argv} itself when the
     * launcher is off.
     */
    public List<String> command(List<String> argv) {
        return command(argv, Map.of());
    }

    /**
     * Like {@link #command(List)}, with plain overrides of the base environment (only {@code TERM}).
     * The whole result is the command line of the {@code sudo} process, which every user can read, so
     * nothing secret may travel here: use {@link #launch} for a variable that must stay private.
     */
    public List<String> command(List<String> argv, Map<String, String> overrides) {
        if (!enabled()) {
            return List.copyOf(argv);
        }
        return command(user(), argv, overrides);
    }

    /**
     * Builds the launcher command line targeting an explicit principal user.
     */
    public List<String> command(String principalUser, List<String> argv, Map<String, String> overrides) {
        if (!enabled()) {
            return List.copyOf(argv);
        }
        validate(principalUser, agentUser);
        requireCommand(argv);
        awaitPreparation();
        List<String> line = baseCommand(principalUser);
        environment(principalUser, overrides).forEach((variable, value) -> line.add(variable + "=" + value));
        line.addAll(argv);
        return List.copyOf(line);
    }

    /**
     * Runs {@code argv} as the run-as user with {@code secrets} in its environment without a secret
     * ever being an argument of a process. {@code sudo} and {@code env} take the command line as
     * arguments, which {@code /proc/<pid>/cmdline} shows to every user, and the sudoers rule allows no
     * {@code --preserve-env}. The secrets therefore go over the standard input of the new process:
     * the command line holds only a fixed {@code sh} prelude that reads one {@code NAME=VALUE} line per
     * secret (the value octal-escaped, so it has no newline, no quote and no NUL), exports it, and
     * {@code exec}s the command through {@code env -u}, which drops the {@code PWD}, {@code SHLVL} and
     * {@code _} the shell adds so the command gets exactly the environment it always had. The command
     * then reads the rest of standard input as if nothing had come first. The caller writes
     * {@link Launch#stdin()} first through {@link Launch#feed(Process)}. The prelude reads byte by
     * byte and stops at a blank line, so it consumes no protocol data, and it refuses to run the
     * command when standard input ends before that line.
     */
    public Launch launch(List<String> argv, Map<String, String> secrets) {
        if (secrets.isEmpty()) {
            return new Launch(command(argv), "");
        }
        if (!enabled()) {
            throw new IllegalStateException("run-as is not enabled");
        }
        requireCommand(argv);
        awaitPreparation();
        StringBuilder framing = new StringBuilder();
        new TreeMap<>(secrets).forEach((variable, value) -> {
            requireVariable(variable, value);
            framing.append(variable).append('=').append(escape(value)).append('\n');
        });
        framing.append('\n');
        List<String> line = baseCommand();
        environment(Map.of()).forEach((variable, value) -> line.add(variable + "=" + value));
        line.add(SHELL);
        line.add("-c");
        line.add(PRELUDE);
        line.add("sh");
        line.addAll(argv);
        return new Launch(List.copyOf(line), framing.toString());
    }

    /**
     * A command line and the ASCII text its process must receive on standard input before anything else.
     */
    public record Launch(List<String> command, String stdin) {

        /**
         * Writes the text the process reads first and flushes them, leaving standard input open for
         * the caller. Does nothing when there are none.
         */
        public void feed(Process process) throws IOException {
            if (stdin.isEmpty()) {
                return;
            }
            OutputStream out = process.getOutputStream();
            out.write(stdin.getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }
    }

    /**
     * The arguments quoted for a POSIX shell, for a place that takes a command as one string.
     */
    public String shellLine(List<String> argv) {
        return argv.stream().map(RunAsLauncher::quote).collect(Collectors.joining(" "));
    }

    /**
     * Recognises a failure of {@code sudo} itself (no rule, no such user, a password needed) in what a
     * command printed, so it is reported as the launcher's failure and not as the command's.
     */
    public Optional<String> launcherFailure(int exitCode, String stderr) {
        if (!enabled() || exitCode == 0 || stderr == null) {
            return Optional.empty();
        }
        return stderr.lines().filter(line -> line.startsWith("sudo:")).findFirst()
                .map(line -> failureMessage(line));
    }

    /**
     * The message for a launcher that could not run the command at all.
     */
    public String failureMessage(String detail) {
        return "run-as launcher failed, so the command was not run (it is never run as the agent instead): "
                + detail;
    }

    /**
     * What one launch at startup found: why the launcher does not work, if it does not, whether
     * {@code cleanup} succeeded and whether the run-as user can create files in the workspace.
     */
    public record Startup(Optional<String> problem, boolean cleanedUp, boolean writable) {
    }

    /**
     * Probes the launcher, runs {@code cleanup} and tests the workspace in a single launch, because each
     * launch costs a {@code sudo} round trip that the boot would otherwise pay once per question.
     */
    public Startup startup(String cleanup, Path workspace) {
        if (!enabled()) {
            return new Startup(Optional.empty(), true, true);
        }
        String script = "if ( " + cleanup + " ) >/dev/null 2>&1; then echo cleaned; fi\n"
                + "if test -w \"$1\" && test -x \"$1\"; then echo writable; fi";
        Process process = null;
        try {
            process = start(List.of(SHELL, "-c", script, "sh", workspace.toString()));
            if (!process.waitFor(LAUNCH_WAIT_SECONDS, TimeUnit.SECONDS)) {
                destroyTree(process);
                return failed("the launcher did not answer within " + LAUNCH_WAIT_SECONDS + " seconds");
            }
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            if (process.exitValue() != 0) {
                return failed("exit " + process.exitValue() + (output.isEmpty() ? "" : ": " + output));
            }
            List<String> lines = output.lines().toList();
            return new Startup(Optional.empty(), lines.contains("cleaned"), lines.contains("writable"));
        } catch (IOException | LauncherException failure) {
            return failed(failure.getMessage());
        } catch (InterruptedException interrupted) {
            destroyTree(process);
            Thread.currentThread().interrupt();
            return failed("interrupted while probing the launcher");
        }
    }

    private static Startup failed(String problem) {
        return new Startup(Optional.of(problem), false, false);
    }

    /**
     * Ends the process and everything below it. The members of the tree belong to the run-as user, so
     * they are killed by {@code kill} running as that user through the launcher, again until none is
     * left (a member may fork while it is being killed); then the launcher process, which exits when its
     * command is gone, is asked to stop. Without run-as the tree is killed directly.
     */
    public void destroyTree(Process process) {
        if (!enabled()) {
            ProcessTree.destroyTree(process);
            return;
        }
        Optional<ProcessHandle> root = ProcessTree.handleOf(process);
        Set<Long> signalled = new HashSet<>();
        for (int round = 0; round < KILL_ROUNDS && root.isPresent(); round++) {
            List<Long> members = root.get().descendants().filter(ProcessHandle::isAlive).map(ProcessHandle::pid)
                    .filter(pid -> !signalled.contains(pid)).toList();
            if (members.isEmpty() || !killThroughLauncher(members)) {
                break;
            }
            signalled.addAll(members);
        }
        root.ifPresent(handle -> handle.descendants().forEach(ProcessHandle::destroyForcibly));
        process.destroy();
        try {
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }

    private boolean killThroughLauncher(List<Long> members) {
        List<String> command = new ArrayList<>(List.of(SHELL, "-c", "kill -KILL -- \"$@\"", "sh"));
        members.stream().filter(pid -> pid > 0).map(String::valueOf).forEach(command::add);
        try {
            Process kill = start(command);
            kill.getOutputStream().close();
            if (!kill.waitFor(LAUNCH_WAIT_SECONDS, TimeUnit.SECONDS)) {
                kill.destroyForcibly();
                Log.warnf("RunAsLauncher: the kill through the launcher did not finish");
                return false;
            }
            return true;
        } catch (IOException | LauncherException failure) {
            Log.warnf("RunAsLauncher: could not kill through the launcher: %s", failure.getMessage());
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private Process start(List<String> argv) throws IOException {
        return builder(argv).redirectErrorStream(true).start();
    }

    private ProcessBuilder builder(List<String> argv) {
        ProcessBuilder builder = new ProcessBuilder(command(argv));
        builder.environment().clear();
        builder.environment().putAll(environment());
        return builder;
    }

    private List<String> baseCommand() {
        return baseCommand(user());
    }

    private List<String> baseCommand(String principalUser) {
        List<String> line = new ArrayList<>();
        line.add(sudo);
        line.add("-n");
        line.add("-u");
        line.add(principalUser);
        line.add(ENV);
        line.add("-i");
        return line;
    }

    private static String normalizeHome(String home) {
        if (home.length() > 1 && home.endsWith("/")) {
            return home.substring(0, home.length() - 1);
        }
        return home;
    }

    private String home(String name) {
        String home = homeOf.apply(name).orElseThrow(() -> new LauncherException(
                "the home directory of the run-as user '" + name + "' is unknown"));
        if (!ABSOLUTE_DIRECTORY.matcher(home).matches()) {
            throw new LauncherException("the home directory of the run-as user '" + name + "' is not a plain absolute path");
        }
        return home;
    }

    private Optional<String> safeValue(String variable) {
        String value = agentEnvironment.get(variable);
        return value != null && SAFE_VALUE.matcher(value).matches() ? Optional.of(value) : Optional.empty();
    }

    private static void validate(String name, String agentUser) {
        if (name == null || !USER_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("qlawkus.shell.run-as '" + name + "' is not a valid user name");
        }
        if (name.equals("root")) {
            throw new IllegalArgumentException("qlawkus.shell.run-as must not be root");
        }
        if (name.equals(agentUser)) {
            throw new IllegalArgumentException("qlawkus.shell.run-as must not be the agent's own user '" + agentUser
                    + "': the boundary would protect nothing");
        }
    }

    private static void requireCommand(List<String> argv) {
        if (argv.isEmpty()) {
            throw new IllegalArgumentException("A command is required");
        }
        String first = argv.get(0);
        if (first.isEmpty() || first.indexOf('=') >= 0 || first.startsWith("-")) {
            throw new IllegalArgumentException("The executable '" + first
                    + "' would be read by env as an assignment or an option");
        }
        for (String argument : argv) {
            if (argument.indexOf('\0') >= 0) {
                throw new IllegalArgumentException("A command argument contains a NUL character");
            }
        }
    }

    private static void requireVariable(String name, String value) {
        if (!VARIABLE_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("'" + name + "' is not a valid environment variable name");
        }
        if (value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("The value of " + name + " contains a NUL character");
        }
    }

    private static Optional<String> cleanIdentity(Optional<String> value) {
        return Optional.ofNullable(value).orElseGet(Optional::empty)
                .map(String::strip)
                .filter(text -> !text.isEmpty());
    }

    private static void requirePlain(Map<String, String> overrides) {
        for (String name : overrides.keySet()) {
            if (!PLAIN_OVERRIDES.contains(name)) {
                throw new IllegalArgumentException("'" + name + "' cannot be set on a command line: "
                        + "a variable that may be a secret goes through launch, over standard input");
            }
        }
    }

    private static String escape(String value) {
        StringBuilder escaped = new StringBuilder();
        for (byte octet : value.getBytes(StandardCharsets.UTF_8)) {
            escaped.append("\\0").append(String.format("%03o", octet & 0xFF));
        }
        return escaped.toString();
    }

    static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    static Optional<String> homeFromPasswd(String user) {
        try {
            for (String line : Files.readAllLines(Path.of("/etc/passwd"), StandardCharsets.UTF_8)) {
                String[] fields = line.split(":", -1);
                if (fields.length >= 6 && fields[0].equals(user) && !fields[5].isBlank()) {
                    return Optional.of(fields[5]);
                }
            }
        } catch (IOException unreadable) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    /**
     * The launcher cannot build a command that is safe to run. The command is not run.
     */
    public static class LauncherException extends RuntimeException {

        public LauncherException(String message) {
            super(message);
        }
    }
}
