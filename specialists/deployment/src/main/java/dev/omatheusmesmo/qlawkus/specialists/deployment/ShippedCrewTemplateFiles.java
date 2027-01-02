package dev.omatheusmesmo.qlawkus.specialists.deployment;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import dev.omatheusmesmo.qlawkus.specialists.ShippedCrewTemplate;
import dev.omatheusmesmo.qlawkus.specialists.ShippedCrewTemplateFile;
import io.quarkus.deployment.ApplicationArchive;

/**
 * Collects the crew templates shipped in {@code META-INF/qlawkus/crew-templates/<id>.yml}. An invalid template stops
 * the build of whoever ships it without repeating its content.
 */
final class ShippedCrewTemplateFiles {

    static final String DIRECTORY = "META-INF/qlawkus/crew-templates";

    private static final String SUFFIX = ".yml";

    private final Map<String, ShippedCrewTemplate> templates = new TreeMap<>();
    private final Map<String, String> archives = new TreeMap<>();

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
            throw new UncheckedIOException("Cannot list the crew templates of " + archive, failure);
        }
    }

    List<ShippedCrewTemplate> templates() {
        return List.copyOf(templates.values());
    }

    private void add(String archive, Path path) {
        String file = path.getFileName().toString();
        ShippedCrewTemplate template = read(archive, file, path);
        String earlier = archives.putIfAbsent(template.id(), archive);
        if (earlier != null) {
            throw refused(archive, file, "the crew template is also shipped by " + earlier);
        }
        templates.put(template.id(), template);
    }

    private static ShippedCrewTemplate read(String archive, String file, Path path) {
        try {
            ShippedCrewTemplate parsed = ShippedCrewTemplateFile.parse(Files.readString(path));
            if (!file.equals(parsed.id() + SUFFIX)) {
                throw refused(archive, file, "id must be the file name without " + SUFFIX);
            }
            return parsed;
        } catch (IllegalArgumentException malformed) {
            throw refused(archive, file, malformed.getMessage());
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot read the crew template " + file + " of " + archive, failure);
        }
    }

    private static IllegalStateException refused(String archive, String file, String reason) {
        return new IllegalStateException(
                "Shipped crew template " + DIRECTORY + "/" + file + " of " + archive + ": " + reason + ".");
    }
}
