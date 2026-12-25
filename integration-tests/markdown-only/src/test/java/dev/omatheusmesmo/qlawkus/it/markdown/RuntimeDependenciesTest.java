package dev.omatheusmesmo.qlawkus.it.markdown;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.quarkus.bootstrap.app.ApplicationModelSerializer;
import io.quarkus.bootstrap.util.BootstrapUtils;
import io.quarkus.maven.dependency.ResolvedDependency;

/**
 * Pins what the database-free distribution carries at runtime, so a new library is a reviewed line in
 * a diff. The list comes from the application model Quarkus resolved for this module, without test
 * dependencies and without versions (a version bump is not a new dependency). When the change is
 * intended, run it with {@code -Dqlawkus.runtime-dependencies.update=true} to rewrite
 * {@code src/test/resources/runtime-dependencies.txt}, and review the cost table of
 * {@code site/content/composition.adoc} when the library is a large one.
 */
class RuntimeDependenciesTest {

    private static final Path PINNED = Path.of("src", "test", "resources", "runtime-dependencies.txt");
    private static final String UPDATE_PROPERTY = "qlawkus.runtime-dependencies.update";
    private static final Set<String> RUNTIME_SCOPES = Set.of("compile", "runtime");

    @Test
    void theDistributionCarriesOnlyThePinnedLibraries() throws IOException {
        Map<String, ResolvedDependency> actual = runtimeDependencies();
        if (Boolean.getBoolean(UPDATE_PROPERTY)) {
            Files.write(PINNED, actual.keySet());
        }
        Set<String> pinned = new TreeSet<>(Files.readAllLines(PINNED));

        List<String> added = actual.entrySet().stream()
                .filter(entry -> !pinned.contains(entry.getKey()))
                .map(entry -> entry.getKey() + " (" + kibibytes(entry.getValue()) + " KiB)")
                .toList();
        List<String> removed = pinned.stream().filter(key -> !actual.containsKey(key)).toList();

        assertTrue(added.isEmpty() && removed.isEmpty(),
                () -> "The runtime dependencies changed. Added: " + added + ". Removed: " + removed
                        + ". If that is intended, rerun with -D" + UPDATE_PROPERTY + "=true");
    }

    private static Map<String, ResolvedDependency> runtimeDependencies() throws IOException {
        Path model = BootstrapUtils.getSerializedTestAppModelPath(Path.of("target"));
        return ApplicationModelSerializer.deserialize(model).getRuntimeDependencies().stream()
                .filter(dependency -> dependency.isJar() && RUNTIME_SCOPES.contains(dependency.getScope()))
                .collect(Collectors.toMap(dependency -> dependency.getGroupId() + ":" + dependency.getArtifactId(),
                        dependency -> dependency, (first, second) -> first, TreeMap::new));
    }

    private static long kibibytes(ResolvedDependency dependency) {
        return dependency.getResolvedPaths().stream().mapToLong(path -> path.toFile().length()).sum() / 1024;
    }
}
