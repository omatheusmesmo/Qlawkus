package dev.omatheusmesmo.qlawkus.skill;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The {@code scripts/} folder of a skill on disk. {@code installed} is true when the Skill Hub wrote it, which
 * it records with a {@link #INSTALLED_MARKER} file inside the folder. Scripts the owner placed by hand, or the
 * agent wrote itself, have no marker, and that difference decides which tool may run them and whether the
 * owner is asked first.
 */
public record SkillScripts(Path dir, boolean installed) {

    /** File the Skill Hub writes inside {@code scripts/}; it names the source the scripts were fetched from. */
    public static final String INSTALLED_MARKER = ".qlawkus-installed";

    private static final String PYTHON_CACHE = "__pycache__/";
    private static final int MAX_DEPTH = 3;
    private static final int MAX_LISTED = 20;

    /** The paths of the first scripts inside the folder, separated by a comma. */
    public String names() throws IOException {
        try (Stream<Path> files = Files.walk(dir, MAX_DEPTH)) {
            return files.filter(Files::isRegularFile)
                    .filter(file -> !file.getFileName().toString().equals(INSTALLED_MARKER))
                    .map(file -> dir.relativize(file).toString()).sorted().limit(MAX_LISTED)
                    .collect(Collectors.joining(", "));
        }
    }

    /** Every file of the folder, the marker of an install too, relative to it. A symbolic link is not one. */
    private List<Path> files() throws IOException {
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)).map(dir::relativize).sorted()
                    .toList();
        }
    }

    /** The scripts themselves, by their path as it is recorded: no marker, and nothing Python keeps beside what it ran. */
    public Map<String, Path> byPath() throws IOException {
        Map<String, Path> scripts = new TreeMap<>();
        for (Path file : files()) {
            String path = file.toString().replace(File.separatorChar, '/');
            if (!path.equals(INSTALLED_MARKER) && !path.contains(PYTHON_CACHE)) {
                scripts.put(path, dir.resolve(file));
            }
        }
        return scripts;
    }

    /**
     * Resolves a script to a real file inside the real scripts folder, for whoever reads it and whoever runs it. The
     * real path is compared, not the written one, so a symbolic link a script folder holds cannot point at a file
     * outside it.
     *
     * @throws IllegalArgumentException when there is no such script, with a message for the model
     */
    public Path resolve(String script) {
        if (script.startsWith("/") || script.contains("\\") || script.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("The script path must be relative, inside the skill's scripts folder.");
        }
        Path candidate = dir.resolve(script).normalize();
        if (!candidate.startsWith(dir) || candidate.equals(dir)) {
            throw new IllegalArgumentException("The script path must stay inside the skill's scripts folder.");
        }
        try {
            Path real = candidate.toRealPath();
            if (!real.startsWith(dir.toRealPath())) {
                throw new IllegalArgumentException("The script resolves outside the skill's scripts folder.");
            }
            if (!Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalArgumentException("'" + script + "' is not a file in the skill's scripts folder.");
            }
            if (real.getFileName().toString().equals(INSTALLED_MARKER)) {
                throw new IllegalArgumentException("'" + script + "' is not a script.");
            }
            return real;
        } catch (IOException e) {
            throw new IllegalArgumentException("No script '" + script + "' in the skill's scripts folder" + listing());
        }
    }

    /** The path of a script that {@link #resolve(String)} gave, as it is recorded. */
    public String relative(Path resolved) {
        try {
            return dir.toRealPath().relativize(resolved).toString().replace(File.separatorChar, '/');
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read the scripts folder " + dir, e);
        }
    }

    private String listing() {
        try {
            String names = names();
            return names.isEmpty() ? "." : ". Available: " + names + ".";
        } catch (IOException e) {
            return ".";
        }
    }
}
