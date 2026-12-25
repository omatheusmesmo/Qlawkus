package dev.omatheusmesmo.qlawkus.tool.shell;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.SecretsConfig;
import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;

/**
 * Startup checks for {@code qlawkus.shell.run-as}. It refuses to start a configuration the boundary
 * cannot hold under (the file tools unconfined, the agent's state readable by other users or inside the
 * workspace), tells the owner once which configured keys the run-as user will never receive.
 *
 * <p>
 * What needs {@code sudo} runs in the background, because each round trip delays the boot, and
 * {@link RunAsLauncher#prepareInBackground} holds back every command until it is done: it probes the
 * launcher so a missing rule shows at boot rather than on the first command, shares a workspace the run-as
 * user cannot write, as one created by an older image is, and prepares the GitHub connection.
 *
 * <p>
 * Nothing here is a value: the warning names keys only.
 */
@ApplicationScoped
public class RunAsStartupCheck {

    static final Set<String> PASS_THROUGH = Set.of("PATH", "HOME", "USER", "LANG", "LC_*", "TZ", "TERM", "SHELL",
            "TMPDIR");

    private static final boolean POSIX = FileSystems.getDefault().supportedFileAttributeViews().contains("posix");

    private static final Set<PosixFilePermission> OWNER_ONLY = PosixFilePermissions.fromString("rwx------");

    private final RunAsLauncher runAs;

    private final ShellConfig shellConfig;

    private final WorkspaceConfinement confinement;

    private final ChildEnvironment childEnvironment;

    private final RunAsGitHubCredentials githubCredentials;

    private final AgentConfig agentConfig;

    private final SecretsConfig secretsConfig;

    private final Path home;

    @Inject
    public RunAsStartupCheck(RunAsLauncher runAs, ShellConfig shellConfig, WorkspaceConfinement confinement,
            ChildEnvironment childEnvironment, RunAsGitHubCredentials githubCredentials, AgentConfig agentConfig,
            SecretsConfig secretsConfig) {
        this(runAs, shellConfig, confinement, childEnvironment, githubCredentials, agentConfig, secretsConfig,
                Path.of(System.getProperty("user.home")));
    }

    RunAsStartupCheck(RunAsLauncher runAs, ShellConfig shellConfig, WorkspaceConfinement confinement,
            ChildEnvironment childEnvironment, RunAsGitHubCredentials githubCredentials, AgentConfig agentConfig,
            SecretsConfig secretsConfig, Path home) {
        this.home = home;
        this.runAs = runAs;
        this.shellConfig = shellConfig;
        this.confinement = confinement;
        this.childEnvironment = childEnvironment;
        this.githubCredentials = githubCredentials;
        this.agentConfig = agentConfig;
        this.secretsConfig = secretsConfig;
    }

    void onStart(@Observes StartupEvent event) {
        check();
    }

    /**
     * Runs the checks and returns the warning it logged, if any. Throws {@link IllegalStateException}
     * for a configuration that must not start.
     */
    public Optional<String> check() {
        if (!runAs.enabled()) {
            githubCredentials.reconcile().ifPresent(problem -> {
                throw new IllegalStateException("GitHub connection setup failed: " + problem);
            });
            return Optional.empty();
        }
        if (!confinement.isRestrictToWorkspace()) {
            throw new IllegalStateException("qlawkus.workspace.restrict-to-workspace=false is refused while "
                    + "qlawkus.shell.run-as is set. Keep restrict-to-workspace true or unset run-as.");
        }
        Path workspace = confinement.getWorkspacePath();
        protectDirectories(protectedDirectories(), workspace);
        protectHome(home, workspace);
        runAs.trustWorkspace(workspace);
        runAs.prepareInBackground(() -> prepare(workspace));
        Optional<String> warning = warning(ignoredKeys());
        warning.ifPresent(message -> Log.warn(message));
        return warning;
    }

    private void prepare(Path workspace) {
        RunAsLauncher.Startup startup = runAs.startup(RunAsGitHubCredentials.LEGACY_CLEANUP, workspace);
        Optional<String> probeProblem = startup.problem();
        probeProblem.ifPresentOrElse(
                problem -> Log.errorf("Run-as launcher is not working, every command will fail until it is fixed "
                        + "(it never falls back to the agent's user): %s", problem),
                () -> {
                    Log.infof("Commands run as '%s' through sudo", runAs.user());
                    if (!startup.writable()) {
                        openHome(workspace);
                        if (!runAs.canWrite(workspace)) {
                            shareWorkspace(workspace);
                        }
                    }
                });
        githubCredentials.reconcile(probeProblem.orElse(null), startup::cleanedUp).ifPresent(problem -> {
            throw new IllegalStateException("Run-as GitHub connection is unavailable: " + problem);
        });
    }

    /**
     * The configured keys that never reach a command while run-as is set, grouped by where they come from.
     */
    List<String> ignoredKeys() {
        List<String> groups = new ArrayList<>();
        Set<String> secrets = new TreeSet<>(childEnvironment.configuredSecrets().keySet());
        secrets.remove(ChildEnvironment.GH_TOKEN);
        if (!secrets.isEmpty()) {
            groups.add("secret-env: " + String.join(", ", secrets));
        }
        Set<String> extras = new TreeSet<>();
        for (String entry : shellConfig.envAllowlist()) {
            if (!PASS_THROUGH.contains(entry)) {
                extras.add(entry);
            }
        }
        if (!extras.isEmpty()) {
            groups.add("env-allowlist: " + String.join(", ", extras));
        }
        Set<String> fileKeys = new TreeSet<>(confinement.getWorkspaceEnv().keySet());
        if (!fileKeys.isEmpty()) {
            groups.add("workspace env file: " + String.join(", ", fileKeys));
        }
        return groups;
    }

    static Optional<String> warning(List<String> ignored) {
        if (ignored.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of("qlawkus.shell.run-as is set, so the run-as user never receives these configured keys "
                + "(names only): " + String.join("; ", ignored)
                + ". GitHub operations run through the application-owned broker; the shell receives no token.");
    }

    List<Path> protectedDirectories() {
        List<Path> directories = new ArrayList<>();
        directories.add(Path.of(agentConfig.state().root()));
        directories.add(Path.of(agentConfig.workingMemory().root()));
        directories.add(Path.of(agentConfig.facts().root()));
        directories.add(Path.of(agentConfig.episodic().root()));
        Path keystore = Path.of(secretsConfig.keystorePath()).toAbsolutePath().getParent();
        if (keystore != null) {
            directories.add(keystore);
        }
        return directories;
    }

    /**
     * Creates each directory owner-only when it is missing, makes it owner-only when it is not, and
     * refuses to start when that cannot be done or when it would contain the workspace (the run-as user
     * must be able to work there).
     */
    static void protectDirectories(List<Path> directories, Path workspace) {
        if (!POSIX) {
            return;
        }
        for (Path directory : directories) {
            Path absolute = directory.toAbsolutePath().normalize();
            try {
                if (!Files.exists(absolute)) {
                    Files.createDirectories(absolute, PosixFilePermissions.asFileAttribute(OWNER_ONLY));
                }
            } catch (IOException e) {
                throw new IllegalStateException("The agent's private directory " + absolute
                        + " does not exist and could not be created owner-only: " + e.getMessage(), e);
            }
            if (!Files.isDirectory(absolute)) {
                continue;
            }
            Path real = realOf(absolute);
            if (workspace.startsWith(real)) {
                throw new IllegalStateException("The agent's private directory " + real + " contains the workspace "
                        + workspace + ", so a command running as the run-as user could not work there. "
                        + "Move the workspace outside it (qlawkus.workspace.root).");
            }
            makeOwnerOnly(real);
        }
    }

    /**
     * The home directory may only be searched, not listed or written, by other users: the run-as user
     * reaches a workspace inside it, and must not see the other files there (a {@code gh} login, a git
     * credential file). Group and other read and write are removed, and so is search when the workspace
     * lives elsewhere. Nothing is granted here: see {@link #openHome}.
     */
    static void protectHome(Path home, Path workspace) {
        if (!POSIX || !Files.isDirectory(home)) {
            return;
        }
        try {
            Set<PosixFilePermission> current = Files.getPosixFilePermissions(home);
            Set<PosixFilePermission> tightened = new HashSet<>(current);
            tightened.removeAll(Set.of(PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_WRITE,
                    PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE));
            if (!holds(home, workspace)) {
                tightened.removeAll(Set.of(PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_EXECUTE));
            }
            if (!tightened.equals(current)) {
                Files.setPosixFilePermissions(home, tightened);
                Log.infof("Run-as: removed group and other read/write from the home directory %s", home);
            }
        } catch (IOException | UnsupportedOperationException e) {
            throw new IllegalStateException("The home directory " + home + " is readable or writable by other "
                    + "users and could not be tightened: " + e.getMessage()
                    + ". Run 'chmod go-rw' on it, or unset qlawkus.shell.run-as.", e);
        }
    }

    /**
     * Lets the run-as group search a home directory that hides the workspace from it. Only that group
     * gets in, and {@link #protectHome} already took its read and write away.
     */
    private void openHome(Path workspace) {
        if (!POSIX || !Files.isDirectory(home)) {
            return;
        }
        OptionalInt group = runAs.groupId();
        try {
            Set<PosixFilePermission> permissions = new HashSet<>(Files.getPosixFilePermissions(home));
            if (group.isEmpty() || !holds(home, workspace)
                    || permissions.contains(PosixFilePermission.OTHERS_EXECUTE)) {
                return;
            }
            Files.setAttribute(home, "unix:gid", group.getAsInt());
            permissions.add(PosixFilePermission.GROUP_EXECUTE);
            Files.setPosixFilePermissions(home, permissions);
            Log.infof("Run-as: the group of '%s' may now search the home directory %s, which holds the workspace",
                    runAs.user(), home);
        } catch (IOException | UnsupportedOperationException e) {
            Log.warnf(e, "Run-as: '%s' cannot reach the workspace %s through the home directory", runAs.user(),
                    workspace);
        }
    }

    private static boolean holds(Path directory, Path path) throws IOException {
        return path.toRealPath().startsWith(directory.toRealPath());
    }

    private void shareWorkspace(Path workspace) {
        if (!POSIX) {
            return;
        }
        Path real = realOf(workspace);
        OptionalInt group = runAs.groupId();
        boolean holdsHome = Files.isDirectory(home) && realOf(home).startsWith(real);
        if (group.isPresent() && !holdsHome) {
            try {
                Set<Path> excluded = new HashSet<>();
                protectedDirectories().stream().filter(Files::exists).forEach(path -> excluded.add(realOf(path)));
                Path envFile = confinement.envFilePath();
                if (Files.exists(envFile)) {
                    excluded.add(realOf(envFile));
                }
                WorkspaceSharing.Result result = WorkspaceSharing.share(real, group.getAsInt(), excluded);
                Log.infof("Run-as: shared the workspace %s with the group of '%s' (%d entries changed, %d could not be)",
                        real, runAs.user(), result.shared(), result.left());
            } catch (IOException | RuntimeException e) {
                Log.warnf(e, "Run-as: sharing the workspace %s stopped", real);
            }
        }
        if (!runAs.canWrite(workspace)) {
            Log.warnf("Run-as: '%s' cannot write the workspace %s, so commands that create or change files there "
                    + "fail. Give its group write access to it (see the secrets documentation).",
                    runAs.user(), real);
        }
    }

    private static Path realOf(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot resolve " + path, e);
        }
    }

    private static void makeOwnerOnly(Path directory) {
        try {
            Set<PosixFilePermission> current = Files.getPosixFilePermissions(directory);
            if (OWNER_ONLY.containsAll(current)) {
                return;
            }
            Files.setPosixFilePermissions(directory, OWNER_ONLY);
            Log.infof("Run-as: made %s owner-only (it was readable by other users)", directory);
        } catch (IOException | UnsupportedOperationException e) {
            throw new IllegalStateException("The agent's private directory " + directory
                    + " is readable by other users and could not be made owner-only: " + e.getMessage()
                    + ". Run 'chmod 700' on it, or unset qlawkus.shell.run-as.", e);
        }
    }
}
