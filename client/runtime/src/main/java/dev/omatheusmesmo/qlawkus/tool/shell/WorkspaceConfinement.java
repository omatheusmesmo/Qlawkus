package dev.omatheusmesmo.qlawkus.tool.shell;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.WorkspaceConfig;
import dev.omatheusmesmo.qlawkus.dto.SecurityResult;
import io.quarkus.logging.Log;

@ApplicationScoped
public class WorkspaceConfinement {

    private static final int MAX_LINKS = 40;

    private final WorkspaceConfig workspaceConfig;
    private final RunAsLauncher runAs;

    @Inject
    public WorkspaceConfinement(WorkspaceConfig workspaceConfig, RunAsLauncher runAs) {
        this.workspaceConfig = workspaceConfig;
        this.runAs = runAs;
    }

    /**
     * Workspace root directory. All path operations are confined to this directory and its subdirectories.
     * Default: {@code .} (current working directory where the Quarkus service runs).
     */
    String workspaceRoot;

    /**
     * Whether workspace confinement is active. When {@code false}, path checks always pass.
     */
    boolean restrictToWorkspace;

    /**
     * Environment variables loaded from {@code .qlawkus.env}.
     * Injected into all child processes spawned by ShellTool and PtySessionManager.
     */
    volatile Map<String, String> workspaceEnv = Collections.emptyMap();

    @PostConstruct
    void init() {
        this.workspaceRoot = workspaceConfig.root();
        requireRestrictionWithRunAs(workspaceConfig.restrictToWorkspace());
        this.restrictToWorkspace = workspaceConfig.restrictToWorkspace();
        Path workspace = Path.of(workspaceRoot).toAbsolutePath().normalize();
        validateWorkspace(workspace);
        ensureWorkspaceExists(workspace);
        loadEnv();
        Log.infof("WorkspaceConfinement: root=%s restrictToWorkspace=%s", workspace, restrictToWorkspace);
    }

    public SecurityResult check(String name) {
        return confine(name).security();
    }

    /**
     * Resolves a name once and says whether it stays in the workspace. A name that leaves it as written is refused before
     * anything on disk is looked at, and one that leaves it through a symbolic link is refused after the links are
     * followed. With the restriction off, the whole filesystem is allowed.
     */
    public ConfinedPath confine(String name) {
        SecurityResult otherHome = rejectOtherUserHome(name);
        if (otherHome != null) {
            return ConfinedPath.refused(otherHome);
        }
        Path workspace = getWorkspacePath();
        Path allowed = restrictToWorkspace ? workspace : workspace.getRoot();
        try {
            Path requested = absolute(name, workspace);
            Path written = requested.normalize();
            if (!written.startsWith(allowed) && !written.startsWith(configuredRoot())) {
                return escapes(name, written, workspace);
            }
            Path resolved = realPathOfNearest(requested);
            if (!resolved.startsWith(allowed)) {
                return escapes(name, resolved, workspace);
            }
            return ConfinedPath.allowed(resolved, name);
        } catch (IOException | RuntimeException e) {
            Log.warnf("WorkspaceConfinement: cannot resolve paths: name='%s', workspace='%s'", name, workspaceRoot);
            return ConfinedPath.refused(new SecurityResult(true,
                    "Cannot resolve working directory (workspace root: " + workspace + ").",
                    "path_resolution", name != null ? name : workspaceRoot));
        }
    }

    private static ConfinedPath escapes(String name, Path resolved, Path workspace) {
        Log.warnf("WorkspaceConfinement: path escapes workspace: name='%s' (resolved='%s'), workspace='%s'",
                name, resolved, workspace);
        return ConfinedPath.refused(new SecurityResult(true,
                "Working directory escapes workspace root (" + workspace + ").",
                "path_traversal", name));
    }

    /**
     * {@link #confine} for a directory to work in: a named one must also exist. The workspace itself is the answer when no
     * name is given.
     */
    public ConfinedPath confineWorkdir(String workdir) {
        ConfinedPath confined = confine(workdir);
        if (confined.blocked() || workdir == null || workdir.isBlank() || Files.isDirectory(confined.path())) {
            return confined;
        }
        Log.warnf("WorkspaceConfinement: workdir does not exist: workdir='%s' (resolved='%s')", workdir, confined.path());
        return ConfinedPath.refused(new SecurityResult(true,
                "Working directory does not exist: " + workdirDisplay(confined.path(), getWorkspacePath()),
                "workdir_missing", workdir));
    }

    public Path getWorkspacePath() {
        try {
            return workspaceReal();
        } catch (IOException | RuntimeException e) {
            return configuredRoot();
        }
    }

    private Path configuredRoot() {
        return Path.of(workspaceRoot).toAbsolutePath().normalize();
    }

    private Path workspaceReal() throws IOException {
        return realPathOfNearest(Path.of(workspaceRoot).toAbsolutePath());
    }

    public boolean isRestrictToWorkspace() {
        return restrictToWorkspace;
    }

    public void setRestrictToWorkspace(boolean value) {
        requireRestrictionWithRunAs(value);
        this.restrictToWorkspace = value;
    }

    /**
     * The file tools run in the agent's process with the agent's rights, and a command running as the
     * run-as user can plant links in the workspace. With run-as set, the workspace confinement is the
     * only thing between the file tools and the agent's own state, so it cannot be switched off.
     */
    private void requireRestrictionWithRunAs(boolean restrict) {
        if (runAs.enabled() && !restrict) {
            throw new IllegalStateException("qlawkus.workspace.restrict-to-workspace=false is refused while "
                    + "qlawkus.shell.run-as is set: the file tools would read and write the agent's own files. "
                    + "Keep restrict-to-workspace true or unset run-as.");
        }
    }

    /**
     * The real path a name refers to, resolved the way the filesystem does it. A relative name is
     * resolved against the workspace, not the process directory. A name that does not exist yet is
     * resolved through its nearest existing parent, so a symbolic link in that parent is followed and a
     * new file under a linked directory is seen at its real location. Returns {@code null} when it cannot
     * be resolved, which callers treat as a refusal.
     */
    public Path resolveCanonical(String pathStr) {
        try {
            return realPathOfNearest(absolute(pathStr, workspaceReal()));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static Path absolute(String name, Path workspace) {
        String expanded = expandTildeToWorkspace(name);
        return expanded == null || expanded.isBlank() ? workspace : workspace.resolve(expanded);
    }

    static Path realPathOfNearest(Path absolute) throws IOException {
        return resolveLinks(absolute, new int[1]);
    }

    private static Path resolveLinks(Path absolute, int[] followed) throws IOException {
        Path current = absolute.getRoot();
        boolean exists = true;
        for (Path element : absolute) {
            String name = element.toString();
            if (name.isEmpty() || name.equals(".")) {
                continue;
            }
            if (name.equals("..")) {
                Path parent = current.getParent();
                current = parent == null ? current : parent;
                continue;
            }
            Path next = current.resolve(name);
            if (exists && Files.isSymbolicLink(next)) {
                if (++followed[0] > MAX_LINKS) {
                    throw new IOException("Too many symbolic links: " + absolute);
                }
                Path target = Files.readSymbolicLink(next);
                next = resolveLinks(target.isAbsolute() ? target : current.resolve(target), followed);
            }
            if (exists && !Files.exists(next, LinkOption.NOFOLLOW_LINKS)) {
                exists = false;
            }
            current = next;
        }
        return current;
    }

    Path envFilePath() {
        return getWorkspacePath().resolve(workspaceConfig.envFile());
    }

    /**
     * Returns the environment variables loaded from {@code .qlawkus.env}.
     * These are injected into all child processes.
     */
    public Map<String, String> getWorkspaceEnv() {
        return Collections.unmodifiableMap(workspaceEnv);
    }

    /**
     * Reloads environment variables from {@code .qlawkus.env} without restart.
     * Like {@code source ~/.bashrc} — cheap operation (reads one text file).
     */
    public Map<String, String> reloadEnv() {
        loadEnv();
        return getWorkspaceEnv();
    }

    void loadEnv() {
        Path envFile = envFilePath();
        if (!Files.exists(envFile) || !Files.isRegularFile(envFile)) {
            Log.debugf("WorkspaceConfinement: no env file at %s", envFile);
            workspaceEnv = Collections.emptyMap();
            return;
        }

        Map<String, String> env = new LinkedHashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(envFile)) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq > 0) {
                    String key = line.substring(0, eq).trim();
                    String value = line.substring(eq + 1).trim();
                    if (value.startsWith("\"") && value.endsWith("\"") && value.length() > 1) {
                        value = value.substring(1, value.length() - 1);
                    } else if (value.startsWith("'") && value.endsWith("'") && value.length() > 1) {
                        value = value.substring(1, value.length() - 1);
                    }
                    env.put(key, value);
                }
            }
            workspaceEnv = Collections.unmodifiableMap(env);
            Log.infof("WorkspaceConfinement: loaded %d env vars from %s", env.size(), envFile);
        } catch (IOException e) {
            Log.warnf("WorkspaceConfinement: failed to read env file %s: %s", envFile, e.getMessage());
            workspaceEnv = Collections.emptyMap();
        }
    }

    void validateWorkspace(Path workspace) {
        String str = workspace.toString();
        if ("/".equals(str)) {
            throw new IllegalStateException("Workspace root cannot be '/'. Refusing to start with unrestricted access.");
        }
        String home = System.getProperty("user.home");
        if (home != null) {
            Path homePath = Path.of(home).toAbsolutePath().normalize();
            if (homePath.equals(workspace)) {
                throw new IllegalStateException(
                        "Workspace root cannot be the user home directory '" + home + "'. Use a subdirectory instead.");
            }
        }
    }

    /**
     * Maps {@code ~} and {@code ~/path} to the workspace root (the agent's home for tools).
     * Other {@code ~user} forms are not expanded here; {@link #check} rejects them.
     */
    static String expandTildeToWorkspace(String pathStr) {
        if (pathStr == null || pathStr.isBlank()) {
            return pathStr;
        }
        String trimmed = pathStr.trim();
        if (trimmed.equals("~")) {
            return "";
        }
        if (trimmed.startsWith("~/")) {
            String rest = trimmed.substring(2);
            return rest.isEmpty() ? "" : rest;
        }
        return trimmed;
    }

    private static SecurityResult rejectOtherUserHome(String workdir) {
        if (workdir == null || workdir.isBlank()) {
            return null;
        }
        String trimmed = workdir.trim();
        if (trimmed.startsWith("~") && trimmed.length() > 1 && trimmed.charAt(1) != '/') {
            return new SecurityResult(true,
                    "Working directory syntax is not supported: only ~ and paths under ~/ are allowed (workspace root).",
                    "path_traversal", workdir);
        }
        return null;
    }

    private static String workdirDisplay(Path resolved, Path workspace) {
        try {
            Path relative = workspace.relativize(resolved);
            if (!relative.isAbsolute() && !relative.toString().startsWith("..")) {
                return relative.toString();
            }
        } catch (RuntimeException ignored) {
            return resolved.toString();
        }
        return resolved.toString();
    }

    void ensureWorkspaceExists(Path workspace) {
        if (!Files.exists(workspace)) {
            try {
                Files.createDirectories(workspace);
                Log.infof("WorkspaceConfinement: created workspace directory %s", workspace);
            } catch (IOException e) {
                throw new IllegalStateException("Failed to create workspace directory '" + workspace + "': " + e.getMessage(),
                        e);
            }
        }
        if (!Files.isDirectory(workspace)) {
            throw new IllegalStateException("Workspace root '" + workspace + "' is not a directory.");
        }
        if (!Files.isWritable(workspace)) {
            throw new IllegalStateException("Workspace root '" + workspace + "' is not writable.");
        }
    }
}
