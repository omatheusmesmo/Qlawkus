package dev.omatheusmesmo.qlawkus.tool.worktree;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.tool.shell.ChildEnvironment;
import dev.omatheusmesmo.qlawkus.tool.shell.ConfinedPath;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceConfinement;
import io.quarkus.logging.Log;

/**
 * Makes and removes the git worktrees of repositories in the workspace, one per task, under
 * {@code <workspace>/.worktrees}. A worktree is removed only when nothing would be lost with it: no change, no
 * untracked file and no commit that only it has. Only what was made here is ever removed. Hooks, clean and smudge
 * filters and the file monitor that the configuration of a repository names are not run.
 */
@ApplicationScoped
public class GitWorktrees {

    static final String DIRECTORY = ".worktrees";

    private static final Pattern BRANCH = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._/-]{0,99}");
    private static final List<String> SAFE = List.of("-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false",
            "-c", "status.showUntrackedFiles=all");
    private static final int NAME_PART = 40;

    private final WorkspaceConfinement confinement;
    private final GitCommand git;
    private final SecretRedactor redactor;
    private final WorktreeRegistry registry;
    private final SecureRandom random = new SecureRandom();
    private final boolean gitFound = Stream
            .of(Objects.requireNonNullElse(System.getenv("PATH"), "").split(File.pathSeparator))
            .anyMatch(directory -> Files.isExecutable(Path.of(directory, "git")));

    @Inject
    public GitWorktrees(WorkspaceConfinement confinement, RunAsLauncher runAs, ChildEnvironment environment,
            SecretRedactor redactor, AgentConfig agent) {
        this(confinement, runAs, environment, redactor, Path.of(agent.state().root(), "worktrees.json"));
    }

    public GitWorktrees(WorkspaceConfinement confinement, RunAsLauncher runAs, ChildEnvironment environment,
            SecretRedactor redactor, Path registry) {
        this.confinement = confinement;
        this.git = new GitCommand(runAs, environment);
        this.redactor = redactor;
        this.registry = new WorktreeRegistry(registry);
    }

    /** Whether there is a git to run. */
    public boolean available() {
        return gitFound;
    }

    /** Whether there is a worktree, told from the file alone. */
    public boolean any() {
        return registry.exists();
    }

    /** A worktree of {@code repository} on the new branch {@code branch}, which must not exist yet. */
    public synchronized Worktree create(String repository, String branch) {
        Repository source = repository(repository);
        requireBranchName(source, branch);
        if (branchExists(source.root(), branch)) {
            throw new WorktreeException("The branch '" + branch + "' already exists. Choose a new name.");
        }
        return add(source, branch, null);
    }

    /**
     * The worktree of the task {@code holder}, marked in use: the one it already has, or else a new one on
     * {@code branch}, with a suffix when a branch of that name was left behind.
     */
    public synchronized Worktree hold(String holder, String repository, String branch) {
        Optional<Worktree> kept = held(holder);
        if (kept.isPresent() && Files.isDirectory(Path.of(kept.get().path()))) {
            Worktree again = kept.get().withActive(true);
            replace(again);
            return again;
        }
        kept.ifPresent(this::forget);
        Repository source = repository(repository);
        requireBranchName(source, branch);
        String name = branchExists(source.root(), branch) ? branch + "-" + suffix(2) : branch;
        return add(source, name, holder);
    }

    /**
     * Ends the use of the worktree of {@code holder}. One with no change and no commit since it was made is removed
     * with its branch; anything else is kept and returned.
     */
    public synchronized Optional<Worktree> release(String holder) {
        Optional<Worktree> found = held(holder);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Worktree worktree = found.get();
        try {
            Path path = Path.of(worktree.path());
            if (!Files.exists(path)) {
                forget(worktree);
                return Optional.empty();
            }
            Status status = status(worktree, List.of());
            if (!status.changes() && status.commits() == 0) {
                remove(worktree);
                return Optional.empty();
            }
        } catch (WorktreeException failure) {
            Log.warnf("A worktree is kept because it could not be checked or removed: %s", failure.getMessage());
        }
        Worktree kept = worktree.withActive(false);
        replace(kept);
        return Optional.of(kept);
    }

    /**
     * Whether a folder given for a repository stays in the workspace. Whether it holds a repository is found out when a
     * worktree is made.
     */
    public boolean inWorkspace(String repository) {
        return !confinement.confineWorkdir(repository).blocked();
    }

    public synchronized List<Worktree> list() {
        return List.copyOf(registry.read());
    }

    /** The tasks whose worktree is still marked in use. */
    public synchronized List<String> activeHolders() {
        return registry.read().stream().filter(Worktree::active).map(Worktree::holder).filter(Objects::nonNull).toList();
    }

    /** Removes the worktree at {@code path}, unless that would lose something. Its branch stays when it has commits. */
    public synchronized void remove(String path) {
        Path resolved = confined(path);
        Worktree worktree = registry.read().stream().filter(entry -> Path.of(entry.path()).equals(resolved)).findFirst()
                .orElseThrow(() -> new WorktreeException("That is not a worktree made here. List them first."));
        if (worktree.active()) {
            throw new WorktreeException("A running task is using that worktree.");
        }
        if (!Files.exists(resolved)) {
            forget(worktree);
            return;
        }
        Status status = status(worktree, List.of("--exclude=" + worktree.branch(), "--branches", "--remotes"));
        if (status.changes()) {
            throw new WorktreeException("Not removed: it holds changes that are not committed.");
        }
        if (status.commits() > 0) {
            throw new WorktreeException("Not removed: it holds " + status.commits()
                    + " commit(s) that no other branch has. Push or merge them first.");
        }
        remove(worktree);
    }

    /** What {@link #remove} would find in a worktree, in words. */
    public synchronized String state(Worktree worktree) {
        if (worktree.active()) {
            return "in use by a running task";
        }
        if (!Files.exists(Path.of(worktree.path()))) {
            return "folder gone";
        }
        try {
            Status status = status(worktree, List.of("--exclude=" + worktree.branch(), "--branches", "--remotes"));
            if (status.changes()) {
                return "has uncommitted changes";
            }
            return status.commits() > 0 ? "has " + status.commits() + " commit(s) no other branch has" : "clean";
        } catch (WorktreeException failure) {
            return "cannot be checked: " + failure.getMessage();
        }
    }

    /** What a worktree holds that removing it could lose. */
    record Status(boolean changes, int commits) {
    }

    /** Commits reachable from the head or the branch and from neither {@code base} nor {@code elsewhere}. */
    synchronized Status status(Worktree worktree, List<String> elsewhere) {
        Path path = confined(worktree.path());
        if (!path.toString().equals(worktree.path()) || !Files.isDirectory(path)) {
            throw new WorktreeException("The folder of the worktree was moved or replaced.");
        }
        List<String> options = options(path);
        if (!require(git.run(path, options, "rev-parse", "--path-format=absolute", "--show-toplevel"))
                .strip().equals(worktree.path())) {
            throw new WorktreeException("The folder is no longer a worktree.");
        }
        boolean changes = !require(git.run(path, options, "status", "--porcelain", "--untracked-files=all",
                "--ignore-submodules=none")).isBlank();
        List<String> count = new ArrayList<>(List.of("rev-list", "--count", "HEAD"));
        if (branchExists(path, worktree.branch())) {
            count.add("refs/heads/" + worktree.branch());
        }
        count.add("--not");
        count.add(worktree.base());
        count.addAll(elsewhere);
        String commits = require(git.run(path, options, count.toArray(String[]::new))).strip();
        return new Status(changes, Integer.parseInt(commits));
    }

    private void remove(Worktree worktree) {
        Path repository = confined(worktree.repository());
        require(git.run(repository, options(repository), "worktree", "remove", worktree.path()));
        dropUnusedBranch(repository, worktree);
        drop(worktree);
    }

    private void forget(Worktree worktree) {
        try {
            Path repository = confined(worktree.repository());
            git.run(repository, options(repository), "worktree", "remove", worktree.path());
            dropUnusedBranch(repository, worktree);
        } catch (WorktreeException failure) {
            Log.debugf("A worktree whose folder is gone could not be pruned: %s", failure.getMessage());
        }
        drop(worktree);
    }

    private void dropUnusedBranch(Path repository, Worktree worktree) {
        if (!branchExists(repository, worktree.branch())) {
            return;
        }
        GitCommand.Result own = git.run(repository, SAFE, "rev-list", "--count", "refs/heads/" + worktree.branch(),
                "--not", worktree.base());
        if (own.ok() && own.out().strip().equals("0")) {
            git.run(repository, SAFE, "branch", "-D", worktree.branch());
        }
    }

    private Worktree add(Repository source, String branch, String holder) {
        Path folder = folder();
        String name = part(source.root().getFileName().toString()) + "-" + part(branch.replace('/', '-')) + "-"
                + suffix(3);
        Path path = confined(folder.resolve(name).toString());
        if (!path.startsWith(folder)) {
            throw new WorktreeException("The folder for worktrees leaves the workspace.");
        }
        Path root = source.root();
        List<String> options = options(root);
        String base = require(git.run(root, options, "rev-parse", "--verify", "HEAD^{commit}")).strip();
        GitCommand.Result current = git.run(root, options, "symbolic-ref", "--quiet", "--short", "HEAD");
        Worktree worktree = new Worktree(path.toString(), root.toString(), base,
                current.ok() ? current.out().strip() : null, branch, holder, holder != null, Instant.now());
        List<Worktree> all = registry.read();
        all.add(worktree);
        registry.write(all);
        try {
            require(git.run(root, options, "worktree", "add", "--no-track", "-b", branch, path.toString(), base));
        } catch (WorktreeException failure) {
            drop(worktree);
            throw failure;
        }
        return worktree;
    }

    private record Repository(Path root) {
    }

    private Repository repository(String name) {
        ConfinedPath confined = confinement.confineWorkdir(name);
        if (confined.blocked()) {
            throw new WorktreeException("The repository must be a folder in the workspace.");
        }
        Path directory = confined.path();
        GitCommand.Result located = git.run(directory, SAFE, "rev-parse", "--path-format=absolute", "--show-toplevel",
                "--git-common-dir");
        List<String> lines = located.out().lines().toList();
        if (!located.ok() || lines.size() != 2) {
            throw new WorktreeException("That is not a git repository with a checkout.");
        }
        Path root = confined(lines.get(0));
        confined(lines.get(1));
        return new Repository(root);
    }

    private Path folder() {
        Path folder = confined(confinement.getWorkspacePath().resolve(DIRECTORY).toString());
        try {
            Files.createDirectories(folder);
            Files.writeString(folder.resolve(".gitignore"), "*\n", StandardOpenOption.CREATE_NEW);
        } catch (FileAlreadyExistsException present) {
            Log.debugf("The folder for worktrees was there already");
        } catch (IOException failure) {
            throw new WorktreeException("The folder for worktrees could not be made.");
        }
        return folder;
    }

    private Path confined(String name) {
        ConfinedPath confined = confinement.confine(name);
        if (confined.blocked()) {
            throw new WorktreeException("The path leaves the workspace.");
        }
        return confined.path();
    }

    private void requireBranchName(Repository source, String branch) {
        if (branch == null || !BRANCH.matcher(branch).matches() || branch.equals("HEAD")
                || !git.run(source.root(), SAFE, "check-ref-format", "refs/heads/" + branch).ok()) {
            throw new WorktreeException("That is not a usable branch name.");
        }
    }

    private boolean branchExists(Path directory, String branch) {
        return git.run(directory, SAFE, "rev-parse", "--verify", "--quiet", "refs/heads/" + branch).ok();
    }

    /** The safe options, and each filter the repository configures switched off. */
    private List<String> options(Path directory) {
        GitCommand.Result configured = git.run(directory, SAFE, "config", "--includes", "--show-scope", "--name-only",
                "-z", "--get-regexp", "^filter\\.");
        String[] fields = configured.out().split("\0");
        Set<String> drivers = new LinkedHashSet<>();
        for (int index = 0; index + 1 < fields.length; index += 2) {
            String name = fields[index + 1];
            if (fields[index].equals("local") || fields[index].equals("worktree")) {
                drivers.add(name.substring("filter.".length(), name.lastIndexOf('.')));
            }
        }
        List<String> options = new ArrayList<>(SAFE);
        for (String driver : drivers) {
            if (driver.contains("=") || driver.contains("\n")) {
                throw new WorktreeException("The repository configures a filter whose name cannot be switched off.");
            }
            for (String setting : List.of("smudge=", "clean=", "process=", "required=false")) {
                options.add("-c");
                options.add("filter." + driver + "." + setting);
            }
        }
        return options;
    }

    private String require(GitCommand.Result result) {
        if (!result.ok()) {
            Log.debugf("git failed with exit %d: %s", result.exit(), redactor.redactOutput(result.err().strip()));
            throw new WorktreeException("git failed, and nothing was removed.");
        }
        return result.out();
    }

    private Optional<Worktree> held(String holder) {
        return registry.read().stream().filter(entry -> holder.equals(entry.holder())).findFirst();
    }

    private void replace(Worktree worktree) {
        List<Worktree> all = registry.read();
        all.replaceAll(entry -> entry.path().equals(worktree.path()) ? worktree : entry);
        registry.write(all);
    }

    private void drop(Worktree worktree) {
        List<Worktree> all = registry.read();
        all.removeIf(entry -> entry.path().equals(worktree.path()));
        registry.write(all);
    }

    private String suffix(int bytes) {
        byte[] value = new byte[bytes];
        random.nextBytes(value);
        return HexFormat.of().formatHex(value);
    }

    private static String part(String text) {
        String clean = text.replaceAll("[^A-Za-z0-9._-]", "-");
        return clean.length() > NAME_PART ? clean.substring(0, NAME_PART) : clean;
    }
}
