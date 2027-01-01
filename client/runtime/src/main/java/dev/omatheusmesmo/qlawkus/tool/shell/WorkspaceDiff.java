package dev.omatheusmesmo.qlawkus.tool.shell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.dto.WorkspaceDiffView;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceFileChange;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceFileChange.Status;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceRepositories;
import io.quarkus.logging.Log;

/**
 * The changes of the git repositories under the workspace, for the owner to read. Everything in a repository may have been
 * written by the model or by a stranger, so git never reads the repository's own configuration to make a diff: it runs on a
 * throwaway git directory of ours that borrows the repository's objects and work tree and a copy of its index. Filters,
 * external diff drivers, textconv, fsmonitor and hooks are all configuration, so none of them exists there.
 */
@ApplicationScoped
public class WorkspaceDiff {

    public sealed interface Outcome {
        record Found(WorkspaceDiffView view) implements Outcome {
        }

        record Refused(String reason) implements Outcome {
        }

        record Missing(String reason) implements Outcome {
        }

        record Failed(String reason) implements Outcome {
        }
    }

    record Limits(Duration timeout, int captureBytes, int fileChars, int totalChars, int files, int untrackedContents) {
        static final Limits DEFAULT = new Limits(Duration.ofSeconds(30), 4 << 20, 64 << 10, 512 << 10, 500, 100);
    }

    private static final Duration CLEANUP = Duration.ofSeconds(10);
    private static final int MAX_DEPTH = 7;
    private static final int MAX_DIRECTORIES = 20_000;
    private static final int MAX_REPOSITORIES = 200;

    private final WorkspaceConfinement confinement;
    private final RunAsLauncher runAs;
    private final SecretRedactor redactor;
    private final Limits limits;

    @Inject
    public WorkspaceDiff(WorkspaceConfinement confinement, RunAsLauncher runAs, SecretRedactor redactor) {
        this(confinement, runAs, redactor, Limits.DEFAULT);
    }

    WorkspaceDiff(WorkspaceConfinement confinement, RunAsLauncher runAs, SecretRedactor redactor, Limits limits) {
        this.confinement = confinement;
        this.runAs = runAs;
        this.redactor = redactor;
        this.limits = limits;
    }

    /** The directories under the workspace that hold a {@code .git}. Symbolic links are not followed. */
    public WorkspaceRepositories repositories() {
        Path workspace = confinement.getWorkspacePath();
        Finder finder = new Finder(workspace);
        try {
            Files.walkFileTree(workspace, EnumSet.noneOf(FileVisitOption.class), MAX_DEPTH, finder);
        } catch (IOException e) {
            Log.warnf("WorkspaceDiff: cannot list repositories: %s", e.getMessage());
            finder.truncated = true;
        }
        finder.found.sort(Comparator.naturalOrder());
        return new WorkspaceRepositories(finder.found.stream().map(redactor::redact).toList(), finder.truncated);
    }

    public Outcome diff(String repository) {
        try {
            return new Outcome.Found(read(locate(repository)));
        } catch (Stop stop) {
            return stop.outcome;
        } catch (RunAsLauncher.LauncherException | IOException e) {
            Log.warnf("WorkspaceDiff: %s", redactor.redact(e.getMessage()));
            return new Outcome.Failed(redactor.redact("git could not be run: " + e.getMessage()));
        }
    }

    private record Repository(String name, Path workTree, Path gitDir, Path commonDir) {
    }

    private static final class Stop extends RuntimeException {
        private final transient Outcome outcome;

        private Stop(Outcome outcome) {
            super(null, null, false, false);
            this.outcome = outcome;
        }
    }

    private static Stop refused(String reason) {
        return new Stop(new Outcome.Refused(reason));
    }

    private Repository locate(String name) throws IOException {
        Path workTree = inside(name);
        Path dotGit = workTree.resolve(".git");
        if (!Files.isDirectory(workTree) || !Files.exists(dotGit, LinkOption.NOFOLLOW_LINKS)) {
            throw new Stop(new Outcome.Missing("Not a git repository."));
        }
        Path gitDir = inside(dotGit.toString());
        if (Files.isRegularFile(gitDir)) {
            String pointer = head(gitDir);
            if (!pointer.startsWith("gitdir:")) {
                throw new Stop(new Outcome.Missing("Not a git repository."));
            }
            gitDir = inside(workTree.resolve(pointer.substring("gitdir:".length()).strip()).toString());
        }
        Path commonFile = gitDir.resolve("commondir");
        Path commonDir = Files.exists(commonFile, LinkOption.NOFOLLOW_LINKS)
                ? inside(gitDir.resolve(head(inside(commonFile.toString()))).toString())
                : gitDir;
        inside(gitDir.resolve("HEAD").toString());
        inside(gitDir.resolve("index").toString());
        Path objects = inside(commonDir.resolve("objects").toString());
        Path alternates = objects.resolve("info").resolve("alternates");
        if (Files.exists(alternates, LinkOption.NOFOLLOW_LINKS)) {
            throw refused("The repository borrows objects from another one (objects/info/alternates).");
        }
        String relative = confinement.getWorkspacePath().relativize(workTree).toString();
        return new Repository(relative.isEmpty() ? "." : relative, workTree, gitDir, commonDir);
    }

    private Path inside(String name) {
        ConfinedPath confined = confinement.confine(name);
        if (confined.blocked() || !confined.path().startsWith(confinement.getWorkspacePath())) {
            throw refused("The path leads outside the workspace.");
        }
        return confined.path();
    }

    private static String head(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            throw new Stop(new Outcome.Missing("Not a git repository."));
        }
        try (var input = Files.newInputStream(file)) {
            return new String(input.readNBytes(4096), StandardCharsets.UTF_8).strip();
        }
    }

    private WorkspaceDiffView read(Repository repository) throws IOException {
        long deadline = System.nanoTime() + limits.timeout().toNanos();
        String gitDir = "--git-dir=" + repository.gitDir();
        String format = required(git(repository.workTree(), deadline, List.of(),
                List.of(gitDir, "rev-parse", "--show-object-format"))).strip();
        Result head = git(repository.workTree(), deadline, List.of(),
                List.of(gitDir, "rev-parse", "--verify", "--quiet", "HEAD"));

        Path shadow = shadowDirectory(repository.workTree(), deadline);
        try {
            initialize(shadow, format, repository.workTree(), deadline);
            List<String> environment = List.of("GIT_OBJECT_DIRECTORY=" + repository.commonDir().resolve("objects"),
                    "GIT_INDEX_FILE=" + copyIndex(repository, shadow, deadline));
            List<String> options = List.of("--git-dir=" + shadow.resolve(".git"), "--work-tree=" + repository.workTree(), "-c",
                    "core.quotePath=false", "-c", "core.excludesFile=" + repository.commonDir().resolve("info/exclude"));
            String base = head.exit() == 0 ? head.output().strip()
                    : required(git(repository.workTree(), deadline, environment,
                            with(options, "hash-object", "-t", "tree", "/dev/null"))).strip();

            Result tracked = git(repository.workTree(), deadline, environment,
                    with(options, "diff", "--raw", "--patch", "-z", "-M", "--no-color", "--no-ext-diff", "--no-textconv",
                            "--ignore-submodules=dirty", base, "--"));
            required(tracked);
            Changes changes = new Changes();
            parse(tracked, changes);
            addUntracked(repository.workTree(), deadline, environment, options, changes);
            return new WorkspaceDiffView(redactor.redact(repository.name()), changes.files, changes.truncated);
        } finally {
            delete(shadow, repository.workTree());
        }
    }

    private static List<String> with(List<String> options, String... command) {
        return Stream.concat(options.stream(), Stream.of(command)).toList();
    }

    /**
     * An empty git directory that belongs to the user who runs git and that nobody else can read: it gets a copy of the
     * index, which names every file of the repository.
     */
    private Path shadowDirectory(Path workTree, long deadline) throws IOException {
        return Path.of(required(run(workTree, deadline, List.of(), List.of("mktemp", "-d"))).strip());
    }

    private void initialize(Path shadow, String objectFormat, Path workTree, long deadline) throws IOException {
        required(git(workTree, deadline, List.of(), List.of("init", "--quiet", "--template=", "--initial-branch=none",
                "--object-format=" + ("sha256".equals(objectFormat) ? "sha256" : "sha1"), shadow.toString())));
    }

    /**
     * {@code git diff} saves a refreshed index even with optional locks off, so it gets a copy. The copy keeps the
     * modification time, which git compares with the files to know which of them it has to read again.
     */
    private Path copyIndex(Repository repository, Path shadow, long deadline) throws IOException {
        Path index = repository.gitDir().resolve("index");
        Path copy = shadow.resolve("index");
        if (Files.isRegularFile(index, LinkOption.NOFOLLOW_LINKS)) {
            required(run(repository.workTree(), deadline, List.of(), List.of("cp", "-p", index.toString(), copy.toString())));
        }
        return copy;
    }

    private void delete(Path shadow, Path workTree) {
        try {
            required(run(workTree, System.nanoTime() + CLEANUP.toNanos(), List.of(),
                    List.of("rm", "-rf", shadow.toString())));
        } catch (Stop | RunAsLauncher.LauncherException | IOException e) {
            Log.warnf("WorkspaceDiff: cannot delete %s (%s)", shadow, e.getClass().getSimpleName());
        }
    }

    private static final class Changes {
        private final List<WorkspaceFileChange> files = new ArrayList<>();
        private int chars;
        private boolean truncated;
    }

    private record Entry(String path, String oldPath, Status status, int patches) {
    }

    /** The raw records, then an empty field, then the patches in the order of the records. */
    private void parse(Result result, Changes changes) {
        String output = result.output();
        List<Entry> entries = new ArrayList<>();
        int position = 0;
        while (position < output.length() && output.charAt(position) == ':') {
            int end = output.indexOf('\0', position);
            int pathEnd = end < 0 ? -1 : output.indexOf('\0', end + 1);
            if (pathEnd < 0) {
                break;
            }
            char letter = output.charAt(output.lastIndexOf(' ', end) + 1);
            String path = output.substring(end + 1, pathEnd);
            String oldPath = null;
            if (letter == 'R' || letter == 'C') {
                int newEnd = output.indexOf('\0', pathEnd + 1);
                if (newEnd < 0) {
                    break;
                }
                oldPath = path;
                path = output.substring(pathEnd + 1, newEnd);
                pathEnd = newEnd;
            }
            entries.add(new Entry(path, oldPath, statusOf(letter), letter == 'T' ? 2 : letter == 'U' ? 0 : 1));
            position = pathEnd + 1;
        }
        List<String> patches = patches(output.substring(Math.min(output.length(), position + 1)));
        int next = 0;
        for (Entry entry : entries) {
            if (entry.patches() == 0) {
                continue;
            }
            int end = Math.min(patches.size(), next + entry.patches());
            String patch = String.join("", patches.subList(Math.min(next, end), end));
            boolean partial = next + entry.patches() > patches.size()
                    || result.cut() && end == patches.size();
            next = end;
            add(changes, entry, patch, partial);
        }
        changes.truncated |= result.cut();
    }

    private static Status statusOf(char letter) {
        return switch (letter) {
            case 'A', 'C' -> Status.ADDED;
            case 'D' -> Status.DELETED;
            case 'R' -> Status.RENAMED;
            case 'T' -> Status.TYPE_CHANGED;
            default -> Status.MODIFIED;
        };
    }

    private static List<String> patches(String patch) {
        List<String> chunks = new ArrayList<>();
        int start = patch.indexOf("diff --git ");
        while (start >= 0) {
            int next = patch.indexOf("\ndiff --git ", start);
            chunks.add(next < 0 ? patch.substring(start) : patch.substring(start, next + 1));
            start = next < 0 ? -1 : next + 1;
        }
        return chunks;
    }

    private void addUntracked(Path workTree, long deadline, List<String> environment, List<String> options,
            Changes changes) throws IOException {
        Result listed = git(workTree, deadline, environment, with(options, "ls-files", "--others", "--exclude-standard",
                "-z"));
        required(listed);
        changes.truncated |= listed.cut();
        String output = listed.output();
        int read = 0;
        for (int start = 0, end = output.indexOf('\0'); end >= 0; start = end + 1, end = output.indexOf('\0', start)) {
            String path = output.substring(start, end);
            Entry entry = new Entry(path, null, Status.UNTRACKED, 1);
            if (changes.files.size() >= limits.files()) {
                changes.truncated = true;
                return;
            }
            if (path.endsWith("/")) {
                add(changes, entry, "", false);
            } else if (read++ >= limits.untrackedContents() || changes.chars >= limits.totalChars()) {
                add(changes, entry, "", true);
            } else {
                Result patch = git(workTree, deadline, environment, with(options, "diff", "--no-index", "--no-color",
                        "--no-ext-diff", "--no-textconv", "--", "/dev/null", "-".equals(path) ? "./-" : path));
                add(changes, entry, patch.output(), patch.cut() || patch.exit() > 1);
            }
        }
    }

    /** Redacts the whole patch first, so a cut never leaves part of a token that the patterns no longer match. */
    private void add(Changes changes, Entry entry, String patch, boolean partial) {
        if (changes.files.size() >= limits.files()) {
            changes.truncated = true;
            return;
        }
        String redacted = redactor.redact(patch);
        int allowed = Math.max(0, Math.min(limits.fileChars(), limits.totalChars() - changes.chars));
        String kept = cut(redacted, allowed);
        boolean truncated = partial || kept.length() < redacted.length();
        changes.chars += kept.length();
        changes.truncated |= truncated;
        int hunks = redacted.indexOf("\n@@ ");
        boolean binary = (hunks < 0 ? redacted : redacted.substring(0, hunks)).contains("\nBinary files ");
        changes.files.add(new WorkspaceFileChange(redactor.redact(entry.path()),
                entry.oldPath() == null ? null : redactor.redact(entry.oldPath()), entry.status(), binary, kept, truncated));
    }

    private static String cut(String text, int allowed) {
        if (text.length() <= allowed) {
            return text;
        }
        int end = allowed > 0 && Character.isHighSurrogate(text.charAt(allowed - 1)) ? allowed - 1 : allowed;
        return text.substring(0, end);
    }

    private record Result(int exit, String output, String error, boolean cut) {
    }

    private String required(Result result) {
        if (result.exit() != 0) {
            throw new Stop(new Outcome.Failed(redactor.redact("the changes could not be read: " + result.error().strip())));
        }
        return result.output();
    }

    /**
     * Runs git with an argument list and an environment made from nothing, through the run-as launcher. No shell, no
     * system or user configuration, no lock that would rewrite the index and no fetch of a missing object.
     */
    private Result git(Path workTree, long deadline, List<String> environment, List<String> arguments)
            throws IOException {
        return run(workTree, deadline, environment, Stream.concat(Stream.of("git"), arguments.stream()).toList());
    }

    private Result run(Path workTree, long deadline, List<String> environment, List<String> command)
            throws IOException {
        List<String> argv = new ArrayList<>(List.of(RunAsLauncher.ENV, "-i", "PATH=" + RunAsLauncher.DEFAULT_PATH,
                "HOME=/dev/null", "LC_ALL=C", "GIT_CONFIG_NOSYSTEM=1", "GIT_CONFIG_GLOBAL=/dev/null",
                "GIT_ATTR_NOSYSTEM=1", "GIT_OPTIONAL_LOCKS=0", "GIT_NO_LAZY_FETCH=1", "GIT_TERMINAL_PROMPT=0"));
        argv.addAll(environment);
        argv.addAll(command);
        ProcessBuilder builder = new ProcessBuilder(runAs.command(argv)).directory(workTree.toFile());
        if (runAs.enabled()) {
            builder.environment().clear();
            builder.environment().putAll(runAs.environment());
        }
        Process process = builder.start();
        process.getOutputStream().close();
        OutputCapture output = new OutputCapture(process.getInputStream(), limits.captureBytes(), Integer.MAX_VALUE);
        OutputCapture error = new OutputCapture(process.getErrorStream(), 4096, Integer.MAX_VALUE);
        output.start();
        error.start();
        try {
            if (!process.waitFor(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                runAs.destroyTree(process);
                throw new Stop(new Outcome.Failed("git timed out after " + limits.timeout().toSeconds() + "s."));
            }
            output.join(5000);
            error.join(5000);
        } catch (InterruptedException e) {
            runAs.destroyTree(process);
            Thread.currentThread().interrupt();
            throw new Stop(new Outcome.Failed("git was interrupted."));
        }
        runAs.launcherFailure(process.exitValue(), error.getOutput()).ifPresent(failure -> {
            throw new Stop(new Outcome.Failed(failure));
        });
        String captured = output.getOutput();
        if (output.isTruncated()) {
            captured = captured.substring(0, captured.lastIndexOf('\n') + 1);
        }
        return new Result(process.exitValue(), captured, error.getOutput(), output.isTruncated());
    }

    private static final class Finder extends SimpleFileVisitor<Path> {
        private final Path workspace;
        private final List<String> found = new ArrayList<>();
        private int visited;
        private boolean truncated;

        private Finder(Path workspace) {
            this.workspace = workspace;
        }

        @Override
        public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
            if (directory.getFileName() != null && ".git".equals(directory.getFileName().toString())) {
                return FileVisitResult.SKIP_SUBTREE;
            }
            if (++visited > MAX_DIRECTORIES || found.size() >= MAX_REPOSITORIES) {
                truncated = true;
                return FileVisitResult.TERMINATE;
            }
            if (Files.exists(directory.resolve(".git"), LinkOption.NOFOLLOW_LINKS)) {
                String relative = workspace.relativize(directory).toString();
                found.add(relative.isEmpty() ? "." : relative);
            }
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFileFailed(Path file, IOException failure) {
            return FileVisitResult.CONTINUE;
        }
    }
}
