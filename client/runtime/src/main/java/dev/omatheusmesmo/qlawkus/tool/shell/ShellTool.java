package dev.omatheusmesmo.qlawkus.tool.shell;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;

import com.fasterxml.jackson.databind.JsonNode;

import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import dev.omatheusmesmo.qlawkus.dto.EnvironmentResult;
import dev.omatheusmesmo.qlawkus.dto.ProcessInfo;
import dev.omatheusmesmo.qlawkus.dto.SecurityResult;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.ToolEgress;
import io.quarkus.logging.Log;

@QlawTool
public class ShellTool implements ApprovalSummary {

    public static final boolean IS_WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");

    static final Set<String> WINDOWS_EXTENSIONS = Set.of(".exe", ".bat", ".cmd", ".ps1");

    public static final int SECURITY_BLOCK_EXIT_CODE = -2;

    public static final int CONCURRENT_LIMIT_EXIT_CODE = -3;

    public static final int MISSING_EXECUTABLE_EXIT_CODE = -4;

    public static final int RUN_AS_FAILURE_EXIT_CODE = -5;

    public static final int WORKDIR_MISSING_EXIT_CODE = -6;

    static final Set<String> DEVTOOLS_IMAGE_EXECUTABLES = Set.of("git", "gh");

    /** What mise installs for an executable whose name is not the name of the tool. */
    static final Map<String, String> MISE_TOOLS = Map.of("mvn", "maven java", "npm", "node", "npx", "node",
            "python3", "python", "pip", "python", "javac", "java");

    static final String TOOL_PERSISTENCE_NOTE = "User-space tools installed with mise, pip --user, or npm -g persist in the user home volume. "
            + "System packages (apt) do not persist across container rebuilds; add them to "
            + "docker/workspace/.devcontainer/devcontainer.json and rebuild the image.";

    private final ShellConfig shellConfig;

    /**
     * Workspace root directory for shell command execution.
     * Default: {@code .} (current working directory where the Quarkus service runs).
     */
    String workspaceRoot;

    /**
     * Maximum number of simultaneously running processes the agent may spawn.
     * Additional commands are rejected until a slot frees up. Default: 10.
     */
    public int maxConcurrent;

    /**
     * Maximum bytes captured per stream (stdout/stderr). Output beyond this is truncated.
     * Default: 1048576 (1MB).
     */
    int maxOutputBytes;

    /**
     * Maximum lines returned per stream. Lines beyond this are stripped from the end.
     * Default: 5000.
     */
    int maxOutputLines;

    /**
     * Default command timeout in seconds. Used when runCommand is called without explicit timeout.
     * Default: 30.
     */
    public int defaultTimeout;

    private final CommandFilter commandFilter;
    private final WorkspaceConfinement workspaceConfinement;
    private final ChildEnvironment childEnvironment;
    private final AgentDeliveryContext delivery;
    private final ConversationTokens conversations;
    private final SecretRedactor secretRedactor;
    private final RunAsLauncher runAs;

    @Inject
    public ShellTool(ShellConfig shellConfig, CommandFilter commandFilter, WorkspaceConfinement workspaceConfinement,
            ChildEnvironment childEnvironment, AgentDeliveryContext delivery, ConversationTokens conversations,
            SecretRedactor secretRedactor, RunAsLauncher runAs) {
        this.shellConfig = shellConfig;
        this.commandFilter = commandFilter;
        this.workspaceConfinement = workspaceConfinement;
        this.childEnvironment = childEnvironment;
        this.delivery = delivery;
        this.conversations = conversations;
        this.secretRedactor = secretRedactor;
        this.runAs = runAs;
    }

    private final Map<Long, TrackedProcess> activeProcesses = new ConcurrentHashMap<>();
    private final AtomicInteger runningCount = new AtomicInteger(0);

    private volatile List<String> cachedPathCommands;

    @PostConstruct
    void init() {
        this.workspaceRoot = workspaceConfinement.getWorkspacePath().toString();
        this.maxConcurrent = shellConfig.maxConcurrent();
        this.maxOutputBytes = shellConfig.maxOutputBytes();
        this.maxOutputLines = shellConfig.maxOutputLines();
        this.defaultTimeout = shellConfig.defaultTimeout();
    }

    @Tool("Run a shell command and return structured results: stdout, stderr, exit code, and duration. " +
            "Parameters: command (required) — the shell command to execute, " +
            "workdir (optional) — explicit working directory override. Omit it to run in the configured workspace. " +
            "Run pwd without workdir to find the actual workspace path if needed. " +
            "timeoutSeconds (optional) — execution timeout in seconds (omit to run indefinitely until completion)")
    public CommandResult runCommand(String command, String workdir, Integer timeoutSeconds) {
        long start = System.currentTimeMillis();
        String loggable = secretRedactor.redact(command);

        SecurityResult commandCheck = commandFilter.check(command);
        if (commandCheck.blocked()) {
            Log.warnf("ShellTool: command blocked: %s", secretRedactor.redact(commandCheck.toString()));
            CommandResult result = blockedResult(commandCheck, start);
            auditLog(command, workdir, result.exitCode(), result.durationMs());
            return result;
        }

        ConfinedPath confined = workspaceConfinement.confineWorkdir(workdir);
        if (confined.blocked()) {
            Log.warnf("ShellTool: workdir blocked: %s", secretRedactor.redact(confined.security().toString()));
            CommandResult result = blockedResult(confined.security(), start);
            auditLog(command, workdir, result.exitCode(), result.durationMs());
            return result;
        }

        if (!tryReserveSlot()) {
            Log.warnf("ShellTool: concurrent limit reached (%d/%d) — rejecting '%s'",
                    runningCount.get(), maxConcurrent, loggable);
            CommandResult result = new CommandResult(
                    "",
                    "Concurrent process limit reached (" + maxConcurrent
                            + "). Wait for a process to finish or kill one with killProcess().",
                    CONCURRENT_LIMIT_EXIT_CODE, System.currentTimeMillis() - start, false);
            auditLog(command, workdir, result.exitCode(), result.durationMs());
            return result;
        }

        try {
            CommandResult result = execute(command, confined.path(), timeoutSeconds, start, loggable);
            auditLog(command, workdir, result.exitCode(), result.durationMs());
            return result;
        } finally {
            runningCount.decrementAndGet();
        }
    }

    private boolean tryReserveSlot() {
        while (true) {
            int current = runningCount.get();
            if (current >= maxConcurrent) {
                return false;
            }
            if (runningCount.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    private CommandResult execute(String command, Path dir, Integer timeoutSeconds, long start, String loggable) {
        Log.debugf("ShellTool: executing '%s' in %s (timeout=%s)", loggable, dir,
                timeoutSeconds != null ? timeoutSeconds + "s" : "none");

        if (!Files.isDirectory(dir)) {
            return workdirMissingResult(dir, loggable, start);
        }

        Process process;
        try {
            ProcessBuilder pb = new ProcessBuilder()
                    .command(runAs.command(shellCommand(withConversation(command))))
                    .directory(dir.toFile())
                    .redirectErrorStream(false);
            pb.environment().clear();
            pb.environment().putAll(childEnvironment.build());
            process = pb.start();
        } catch (RunAsLauncher.LauncherException e) {
            return launcherFailed(e.getMessage(), loggable, start);
        } catch (IOException e) {
            if (!Files.isDirectory(dir)) {
                return workdirMissingResult(dir, loggable, start);
            }
            if (runAs.enabled()) {
                return launcherFailed(e.getMessage(), loggable, start);
            }
            Log.errorf(e, "ShellTool: failed to start command '%s'", loggable);
            return new CommandResult("", "Failed to start command: " + e.getMessage(), -1,
                    System.currentTimeMillis() - start, false);
        }

        TrackedProcess tracked = new TrackedProcess(process, loggable, start);
        activeProcesses.put(tracked.pid, tracked);
        try {
            return awaitOutcome(process, tracked, timeoutSeconds, start, loggable);
        } finally {
            activeProcesses.remove(tracked.pid, tracked);
        }
    }

    private CommandResult awaitOutcome(Process process, TrackedProcess tracked, Integer timeoutSeconds,
            long start, String loggable) {
        OutputCapture stdoutCapture = new OutputCapture(process.getInputStream(), maxOutputBytes, maxOutputLines);
        OutputCapture stderrCapture = new OutputCapture(process.getErrorStream(), maxOutputBytes, maxOutputLines);
        stdoutCapture.start();
        stderrCapture.start();

        boolean finished;
        try {
            if (timeoutSeconds != null) {
                finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            } else {
                process.waitFor();
                finished = true;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            runAs.destroyTree(process);
            tracked.settle("interrupted");
            return new CommandResult(
                    redacted(stdoutCapture),
                    redacted(stderrCapture) + "\n[Command interrupted]",
                    -1,
                    System.currentTimeMillis() - start,
                    stdoutCapture.isTruncated() || stderrCapture.isTruncated());
        }

        if (!finished) {
            runAs.destroyTree(process);
            tracked.settle("timed_out");
            Log.warnf("ShellTool: command '%s' timed out after %ds", loggable, timeoutSeconds);
            return new CommandResult(
                    redacted(stdoutCapture),
                    redacted(stderrCapture) + "\n[Command timed out after " + timeoutSeconds + "s]",
                    -1,
                    System.currentTimeMillis() - start,
                    stdoutCapture.isTruncated() || stderrCapture.isTruncated());
        }

        try {
            stdoutCapture.join(5000);
            stderrCapture.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        int exitCode = process.exitValue();
        long duration = System.currentTimeMillis() - start;
        boolean truncated = stdoutCapture.isTruncated() || stderrCapture.isTruncated();

        Optional<String> launcherFailure = runAs.launcherFailure(exitCode, stderrCapture.getOutput());
        if (launcherFailure.isPresent()) {
            tracked.settle("launcher_failed");
            return launcherFailed(launcherFailure.get(), loggable, start);
        }

        tracked.settle("completed");
        Log.debugf("ShellTool: command '%s' finished with exitCode=%d in %dms", loggable, exitCode, duration);

        return new CommandResult(
                redacted(stdoutCapture),
                redacted(stderrCapture),
                exitCode,
                duration,
                truncated);
    }

    private CommandResult workdirMissingResult(Path dir, String loggable, long start) {
        Path workspace = workspaceConfinement.getWorkspacePath();
        String message = "Working directory does not exist or is not a directory: " + dir
                + " (workspace: " + workspace + ")";
        Log.warnf("ShellTool: %s; command '%s' was not run", message, loggable);
        return new CommandResult("", message, WORKDIR_MISSING_EXIT_CODE,
                System.currentTimeMillis() - start, false);
    }

    private CommandResult launcherFailed(String detail, String loggable, long start) {
        String message = detail != null && detail.startsWith("run-as launcher failed")
                ? detail
                : runAs.failureMessage(detail);
        Log.errorf("ShellTool: %s (command '%s')", message, loggable);
        return new CommandResult("", message, RUN_AS_FAILURE_EXIT_CODE, System.currentTimeMillis() - start, false);
    }

    @Tool("Discover the execution environment: OS, default shell, workspace path, and available CLI tools. " +
            "Set refresh=true to rescan PATH for newly installed commands.")
    public EnvironmentResult listEnvironment(boolean refresh) {
        if (refresh || cachedPathCommands == null) {
            cachedPathCommands = scanPath();
            Log.infof("ShellTool: PATH scan found %d available commands", cachedPathCommands.size());
        }

        String os = System.getProperty("os.name", "unknown");
        String shell = IS_WINDOWS ? "cmd"
                : runAs.enabled() ? RunAsLauncher.SHELL : System.getenv().getOrDefault("SHELL", "sh");
        String workspace = workspaceConfinement.getWorkspacePath().toString();

        return new EnvironmentResult(os, shell, workspace, cachedPathCommands, TOOL_PERSISTENCE_NOTE);
    }

    /**
     * Scans all directories in the PATH environment variable for executable files.
     * On Unix: files with execute permission. On Windows: files with known extensions (.exe, .bat, .cmd, .ps1).
     * Returns a sorted, deduplicated list of command names.
     */
    public List<String> scanPath() {
        Set<String> commands = new TreeSet<>();

        String pathEnv = runAs.enabled() ? runAs.path() : System.getenv("PATH");
        if (pathEnv == null || pathEnv.isBlank()) {
            return List.of();
        }

        String separator = IS_WINDOWS ? ";" : ":";
        for (String dir : pathEnv.split(separator)) {
            File directory = new File(dir);
            if (!directory.isDirectory()) {
                continue;
            }
            File[] files = directory.listFiles();
            if (files == null) {
                continue;
            }
            for (File file : files) {
                if (!file.isFile()) {
                    continue;
                }
                if (IS_WINDOWS) {
                    String name = file.getName().toLowerCase();
                    for (String ext : WINDOWS_EXTENSIONS) {
                        if (name.endsWith(ext)) {
                            commands.add(file.getName().substring(0, name.length() - ext.length()));
                            break;
                        }
                    }
                } else {
                    if (Files.isExecutable(file.toPath())) {
                        commands.add(file.getName());
                    }
                }
            }
        }

        return List.copyOf(commands);
    }

    @Tool("List processes spawned by the agent that are still tracked, with pid, command, and status")
    public List<ProcessInfo> listActiveProcesses() {
        List<ProcessInfo> processes = activeProcesses.values().stream()
                .sorted(Comparator.comparingLong(tp -> tp.startedAtMs))
                .map(tp -> new ProcessInfo(tp.pid, tp.command, tp.startedAtMs, tp.status.get()))
                .toList();

        Log.debugf("ShellTool: listActiveProcesses — %d tracked processes", processes.size());
        return processes;
    }

    @Tool("Kill a running process by PID. Use listActiveProcesses to find the PID first. " +
            "Parameter: pid (required) — the process ID to kill")
    @ToolEgress(false)
    public CommandResult killProcess(long pid) {
        TrackedProcess tracked = activeProcesses.get(pid);
        if (tracked == null) {
            return new CommandResult("", "No tracked process with PID " + pid, -1, 0, false);
        }

        try {
            if (tracked.process.isAlive()) {
                runAs.destroyTree(tracked.process);
                tracked.settle("killed");
                Log.infof("ShellTool: killed process pid=%d command='%s'", pid, tracked.command);
                return new CommandResult("Process " + pid + " killed", "", 0, 0, false);
            }
            tracked.settle("already_dead");
            return new CommandResult("Process " + pid + " was already terminated", "", 0, 0, false);
        } catch (Exception e) {
            return new CommandResult("", "Failed to kill process " + pid + ": " + e.getMessage(), -1, 0, false);
        }
    }

    @Tool("Check whether a command and workdir are safe to execute before running them. " +
            "Returns SecurityResult with blocked=true/false, reason, and matched pattern. " +
            "Parameters: command (required) — the command to check, workdir (optional) — the working directory to check")
    public SecurityResult checkSecurity(String command, String workdir) {
        SecurityResult commandCheck = commandFilter.check(command);
        if (commandCheck.blocked()) {
            return commandCheck;
        }

        if (workdir != null && !workdir.isBlank()) {
            return workspaceConfinement.confineWorkdir(workdir).security();
        }

        return new SecurityResult(false, "", "", command);
    }

    /**
     * Checks if a specific command is available on PATH.
     * Uses native OS probe: {@code command -v} on Unix, {@code where} on Windows.
     */
    public boolean isCommandAvailable(String command) {
        String probeCmd = IS_WINDOWS ? "where " + command + " >nul 2>&1" : "command -v " + command;
        Process p = null;
        try {
            ProcessBuilder builder = new ProcessBuilder()
                    .command(runAs.command(shellCommand(probeCmd)))
                    .redirectErrorStream(true);
            if (runAs.enabled()) {
                builder.environment().clear();
                builder.environment().putAll(runAs.environment());
            }
            p = builder.start();
            boolean finished = p.waitFor(5, TimeUnit.SECONDS);
            if (!finished) {
                runAs.destroyTree(p);
            }
            return finished && p.exitValue() == 0;
        } catch (RunAsLauncher.LauncherException e) {
            Log.warnf("ShellTool: availability probe not run: %s", e.getMessage());
            return false;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            if (p != null) {
                runAs.destroyTree(p);
            }
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * Rejects a command up front when its executable is not on the PATH the command would run with
     * (the workspace env file may override the process PATH), so the model gets a message naming
     * the binary instead of a bare {@code sh: gh: not found}. A path-qualified executable such as
     * {@code ./mvnw} resolves against the workdir, not the PATH, and is never rejected here.
     */
    public Optional<CommandResult> missingExecutable(String executable) {
        String path = runAs.enabled() ? runAs.path()
                : workspaceConfinement.getWorkspaceEnv().getOrDefault("PATH", System.getenv("PATH"));
        if (executable.contains("/") || isOnPath(executable, path)) {
            return Optional.empty();
        }
        String message = "'" + executable + "' is not on the PATH of the Qlawkus process, so the command was not run. "
                + "Install " + executable + " where Qlawkus runs.";
        if (isOnPath("mise", path)) {
            message += " `mise use -g " + MISE_TOOLS.getOrDefault(executable, executable)
                    + "` installs it for the agent's commands and keeps it in the home volume; ask the owner first.";
        } else if (DEVTOOLS_IMAGE_EXECUTABLES.contains(executable)) {
            message += " In a container, build the devtools image (QLAWKUS_IMAGE_VARIANT=devtools), which ships git and gh.";
        }
        Log.warnf("ShellTool: %s", message);
        return Optional.of(new CommandResult("", message, MISSING_EXECUTABLE_EXIT_CODE, 0L, false));
    }

    static boolean isOnPath(String executable, String pathEnv) {
        if (pathEnv == null || pathEnv.isBlank()) {
            return false;
        }
        List<String> names = IS_WINDOWS
                ? WINDOWS_EXTENSIONS.stream().map(ext -> executable + ext).toList()
                : List.of(executable);
        for (String dir : pathEnv.split(File.pathSeparator)) {
            for (String name : names) {
                Path candidate = Path.of(dir.isEmpty() ? "." : dir, name);
                if (Files.isRegularFile(candidate) && (IS_WINDOWS || Files.isExecutable(candidate))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Structured audit log for every command execution.
     * Format: {@code SHELL_CMD | cmd={} | workdir={} | exit={} | duration={}ms}
     */
    public void auditLog(String command, String workdir, int exitCode, long durationMs) {
        String workdirStr = workdir != null ? workdir : workspaceRoot;
        Log.infof("SHELL_CMD | cmd=%s | workdir=%s | exit=%d | duration=%dms",
                secretRedactor.redact(command), workdirStr, exitCode, durationMs);
    }

    /**
     * Whether commands are started as another user ({@code qlawkus.shell.run-as}).
     */
    public boolean runAsEnabled() {
        return runAs.enabled();
    }

    public int getRunningCount() {
        return runningCount.get();
    }

    private String redacted(OutputCapture capture) {
        return secretRedactor.redactOutput(capture.getOutput());
    }

    private CommandResult blockedResult(SecurityResult security, long start) {
        ToolCallOutcome.report(ToolOutcome.REFUSED);
        return new CommandResult(
                "",
                secretRedactor.redact(security.toString()),
                SECURITY_BLOCK_EXIT_CODE,
                System.currentTimeMillis() - start,
                false);
    }

    private String withConversation(String command) {
        if (!runAs.enabled() || delivery.memoryId() == null) {
            return command;
        }
        String token = conversations.newToken();
        conversations.bind(token, delivery.memoryId());
        return ConversationTokens.exportStatement(token)
                + runAs.proxy().map(proxy -> proxy.exportStatement(token)).orElse("") + command;
    }

    public static List<String> shellCommand(String command) {
        if (IS_WINDOWS) {
            return List.of("cmd", "/c", command);
        }
        return List.of("sh", "-c", command);
    }

    static class TrackedProcess {
        final long pid;
        final Process process;
        final String command;
        final long startedAtMs;
        final AtomicReference<String> status = new AtomicReference<>("running");

        TrackedProcess(Process process, String command, long startedAtMs) {
            this.pid = process.pid();
            this.process = process;
            this.command = command;
            this.startedAtMs = startedAtMs;
        }

        /**
         * Records an outcome only while the process is still running, so a kill recorded first
         * is not overwritten by the completion that follows it.
         */
        void settle(String outcome) {
            status.compareAndSet("running", outcome);
        }
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments) {
        return ShellSummaries.TABLE.describe(toolName, arguments);
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments, String language) {
        return ShellSummaries.TABLE.describe(toolName, arguments, language);
    }
}
