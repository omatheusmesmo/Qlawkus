package dev.omatheusmesmo.qlawkus.tool.shell;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.VerificationConfig;
import io.quarkus.logging.Log;

/**
 * Knows which configured projects changed since a conversation was last told, and how their last verification
 * ended. A change is a difference in the size or modification time of a file, or in the set of files, so a write by
 * the shell or by any other process counts like one by a file tool. With no project configured nothing is read.
 */
@ApplicationScoped
public class ProjectVerifications {

    private static final int MAX_CONVERSATIONS = 256;

    record Project(String directory, String command, Duration timeout) {
    }

    private record Stamp(long size, FileTime modified) {
    }

    private record Run(int exitCode, boolean timedOut, Map<String, Stamp> files) {
    }

    private final Map<String, Project> projects = new TreeMap<>();
    private final Set<String> ignored;
    private final int maxSummaryChars;
    private final WorkspaceConfinement confinement;
    private final SecretRedactor redactor;
    private final Map<String, Run> runs = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Map<String, Stamp>>> baselines = Collections
            .synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Map<String, Map<String, Stamp>>> eldest) {
                    return size() > MAX_CONVERSATIONS;
                }
            });

    @Inject
    public ProjectVerifications(VerificationConfig config, WorkspaceConfinement confinement, SecretRedactor redactor) {
        config.projects().forEach((name, project) -> {
            String directory = normalized(name);
            projects.put(directory, new Project(directory, project.command(), project.timeout()));
        });
        this.ignored = config.ignoredDirectories();
        this.maxSummaryChars = config.maxSummaryChars();
        this.confinement = confinement;
        this.redactor = redactor;
    }

    private ProjectVerifications() {
        this.ignored = Set.of();
        this.maxSummaryChars = 0;
        this.confinement = null;
        this.redactor = null;
    }

    /** Verifications with no project, which never read the workspace. */
    public static ProjectVerifications none() {
        return new ProjectVerifications();
    }

    /**
     * Remembers the files of each project for {@code memoryId}, unless a state it was not yet told about is already
     * held, such as one from before an approved call or from a turn that ended with no reply.
     */
    public void begin(Object memoryId) {
        if (projects.isEmpty() || memoryId == null || baselines.containsKey(String.valueOf(memoryId))) {
            return;
        }
        Map<String, Map<String, Stamp>> files = new HashMap<>();
        projects.keySet().forEach(directory -> files.put(directory, files(directory)));
        baselines.putIfAbsent(String.valueOf(memoryId), files);
    }

    /** The lines for the projects whose files changed since {@link #begin}, which forgets what it remembered. */
    public Optional<String> line(Object memoryId) {
        if (projects.isEmpty() || memoryId == null) {
            return Optional.empty();
        }
        var before = baselines.remove(String.valueOf(memoryId));
        if (before == null) {
            return Optional.empty();
        }
        String lines = projects.values().stream().map(project -> line(project, before.get(project.directory())))
                .flatMap(Optional::stream).collect(Collectors.joining("\n"));
        return lines.isEmpty() ? Optional.empty() : Optional.of(lines);
    }

    private Optional<String> line(Project project, Map<String, Stamp> before) {
        Map<String, Stamp> now = files(project.directory());
        if (now.equals(before)) {
            return Optional.empty();
        }
        String command = redact(project.command());
        String where = project.directory().isEmpty() ? "the workspace" : project.directory();
        Run run = runs.get(project.directory());
        if (run == null || !run.files().equals(now)) {
            return Optional.of("Not verified: files in " + where + " changed and `" + command
                    + "` has not run since the last change.");
        }
        if (run.timedOut()) {
            return Optional.of("Verification failed: `" + command + "` in " + where + " timed out after "
                    + project.timeout().toSeconds() + "s.");
        }
        return Optional.of(run.exitCode() == 0
                ? "Verified: `" + command + "` passed in " + where + "."
                : "Verification failed: `" + command + "` in " + where + " ended with exit code " + run.exitCode() + ".");
    }

    /** Whether the owner set a verification command for any project. */
    public boolean configured() {
        return !projects.isEmpty();
    }

    Optional<Project> find(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(projects.get(normalized(name)));
    }

    List<String> names() {
        return projects.keySet().stream().map(directory -> directory.isEmpty() ? "." : directory).toList();
    }

    void record(Project project, int exitCode, boolean timedOut) {
        runs.put(project.directory(), new Run(exitCode, timedOut, files(project.directory())));
    }

    String redact(String text) {
        return redactor.redact(text);
    }

    String summary(String stdout, String stderr) {
        String output = Stream.of(stdout, stderr).filter(part -> !part.isBlank()).map(String::strip)
                .collect(Collectors.joining("\n"));
        return output.length() <= maxSummaryChars ? output
                : "[earlier output dropped]\n" + output.substring(output.length() - maxSummaryChars);
    }

    private static String normalized(String directory) {
        String path = Path.of(directory.strip()).normalize().toString();
        return path.equals(".") ? "" : path;
    }

    private Map<String, Stamp> files(String directory) {
        ConfinedPath confined = confinement.confine(directory);
        Map<String, Stamp> files = new HashMap<>();
        if (confined.blocked() || !Files.isDirectory(confined.path())) {
            return files;
        }
        Path root = confined.path();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                    return !dir.equals(root) && ignored.contains(dir.getFileName().toString())
                            ? FileVisitResult.SKIP_SUBTREE
                            : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    files.put(root.relativize(file).toString(),
                            new Stamp(attributes.size(), attributes.lastModifiedTime()));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException failure) {
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException failure) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            Log.warnf("Verification: could not read the files of a project (%s)", e.getClass().getSimpleName());
        }
        return files;
    }
}
