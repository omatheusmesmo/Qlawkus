package dev.omatheusmesmo.qlawkus.specialists.deployment;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import dev.omatheusmesmo.qlawkus.specialists.ShippedScore;
import dev.omatheusmesmo.qlawkus.specialists.ShippedSpecialist;
import dev.omatheusmesmo.qlawkus.specialists.SpecialistFile;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import io.quarkus.deployment.ApplicationArchive;

/**
 * Collects the roles shipped in {@code META-INF/qlawkus/specialists/<id>.md}. A role that cannot be used stops
 * the build of whoever ships it, so the owner of an instance never meets it. The {@code <id>.score.yml} next to a role
 * says how it did, and it is left out of a role that has none.
 */
final class ShippedSpecialistFiles {

    static final String DIRECTORY = "META-INF/qlawkus/specialists";

    private static final String SUFFIX = ".md";
    private static final String SCORE_SUFFIX = ".score.yml";
    private static final Pattern TOOL_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_.:-]{0,63}");

    private final Map<String, ToolAccessEntry> knownTools;
    private final Map<String, ShippedSpecialist> roles = new TreeMap<>();
    private final Map<String, String> archives = new TreeMap<>();

    ShippedSpecialistFiles() {
        this(Map.of());
    }

    ShippedSpecialistFiles(Map<String, ToolAccessEntry> knownTools) {
        this.knownTools = knownTools == null ? Map.of() : Map.copyOf(knownTools);
    }

    /** Reads the mounted roots: {@code getResolvedPaths()} names the file of a jar and shows nothing in it. */
    void collect(ApplicationArchive archive) {
        String name = archive.getKey() == null ? "the application" : archive.getKey().toGacString();
        archive.getRootDirectories().forEach(root -> collect(name, root));
    }

    void collect(String archive, Path root) {
        Path directory = root.resolve(DIRECTORY);
        if (!Files.isDirectory(directory)) {
            return;
        }
        try (Stream<Path> files = Files.list(directory)) {
            files.filter(file -> file.getFileName().toString().endsWith(SUFFIX)).sorted()
                    .forEach(file -> add(archive, file));
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot list the specialists of " + archive, failure);
        }
    }

    List<ShippedSpecialist> roles() {
        return List.copyOf(roles.values());
    }

    private void add(String archive, Path path) {
        String file = path.getFileName().toString();
        var role = read(archive, file, path);
        String earlier = archives.putIfAbsent(role.id(), archive);
        if (earlier != null) {
            throw refused(archive, file, "the specialist is also shipped by " + earlier);
        }
        roles.put(role.id(), role);
    }

    private ShippedSpecialist read(String archive, String file, Path path) {
        try {
            var parsed = SpecialistFile.parse(Files.readString(path));
            if (!file.equals(parsed.name() + SUFFIX)) {
                throw refused(archive, file, "name must be the file name without " + SUFFIX);
            }
            List<String> tools = validatedTools(archive, file, parsed.tools());
            if (parsed.model() != null && !parsed.model().equals("default")) {
                throw refused(archive, file, "model must be default, because the owner decides which tiers are permitted");
            }
            if (parsed.instructions().contains("PRIVATE KEY-----")) {
                throw refused(archive, file, "the instructions hold a private key");
            }
            Path score = path.resolveSibling(parsed.name() + SCORE_SUFFIX);
            return new ShippedSpecialist(parsed.name(), parsed.description(), parsed.instructions(), parsed.area(),
                    Files.exists(score) ? ShippedScore.parse(Files.readString(score), parsed.instructions()) : null,
                    parsed.enabledByDefault(), tools);
        } catch (IllegalArgumentException malformed) {
            throw refused(archive, file, malformed.getMessage());
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot read the specialist " + file + " of " + archive, failure);
        }
    }

    private List<String> validatedTools(String archive, String file, List<String> raw) {
        List<String> tools = raw.stream().distinct().toList();
        for (String tool : tools) {
            if (tool == null || !TOOL_NAME.matcher(tool).matches()) {
                throw refused(archive, file, "tool name must match " + TOOL_NAME.pattern());
            }
            ToolAccessEntry entry = knownTools.get(tool);
            if (entry == null) {
                continue;
            }
            if (entry.accessClass() != AccessClass.READ) {
                throw refused(archive, file, "tool '" + tool + "' has access class " + entry.accessClass()
                        + ", and a shipped specialist may only list READ tools");
            }
            if (entry.egress().possible()) {
                throw refused(archive, file, "tool '" + tool
                        + "' can take data out, and a shipped specialist may only list tools that stay in");
            }
            if (entry.outlivesTheTurn()) {
                throw refused(archive, file, "tool '" + tool
                        + "' outlives the turn, and a shipped specialist may only list READ tools");
            }
        }
        return tools;
    }

    private static IllegalStateException refused(String archive, String file, String reason) {
        return new IllegalStateException(
                "Shipped specialist " + DIRECTORY + "/" + file + " of " + archive + ": " + reason + ".");
    }
}
