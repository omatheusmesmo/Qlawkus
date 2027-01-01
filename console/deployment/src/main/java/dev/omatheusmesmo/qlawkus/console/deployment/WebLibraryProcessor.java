package dev.omatheusmesmo.qlawkus.console.deployment;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.RemovedResourceBuildItem;
import io.quarkus.deployment.pkg.builditem.CurateOutcomeBuildItem;
import io.quarkus.maven.dependency.ResolvedDependency;
import io.quarkus.vertx.http.deployment.spi.GeneratedStaticResourceBuildItem;

/**
 * Packages only the files the console loads from its JavaScript libraries. An npm artifact also ships source
 * maps and several builds of the same library, and a native image bundles every file under
 * {@code META-INF/resources}: for Mermaid that is 17 MB, of which the console loads 3 MB.
 *
 * <p>
 * Dev mode and {@code @QuarkusTest} still serve a removed file, so a page that needs another one must add it
 * to {@link #LOADED_FILES}.
 *
 * <p>
 * The web dependency locator leaves the version out of the address of {@code mermaid}, but not of a scoped
 * package such as {@code @xterm/xterm}: it takes the scope for the name of the library. Those are published here
 * at the same kind of address, so no page names a version that an upgrade would change.
 */
class WebLibraryProcessor {

    private static final String MVNPM_GROUP_PREFIX = "org.mvnpm";
    private static final String STATIC_FILES = "META-INF/resources/_static/";

    /** The files a page loads, by {@code groupId:artifactId}, relative to the version directory. */
    static final Map<String, Set<String>> LOADED_FILES = Map.of(
            "org.mvnpm:mermaid", Set.of("dist/mermaid.min.js"),
            "org.mvnpm:dompurify", Set.of("dist/purify.min.js"),
            "org.mvnpm:marked", Set.of("lib/marked.umd.js"),
            "org.mvnpm.at.xterm:xterm", Set.of("lib/xterm.js", "css/xterm.css"),
            "org.mvnpm.at.xterm:addon-fit", Set.of("lib/addon-fit.js"));

    @BuildStep
    void removeUnusedFiles(CurateOutcomeBuildItem application, BuildProducer<RemovedResourceBuildItem> removed) {
        for (ResolvedDependency dependency : application.getApplicationModel().getRuntimeDependencies()) {
            if (LOADED_FILES.containsKey(libraryKey(dependency))) {
                Set<String> files = isScoped(dependency) ? allFiles(dependency) : unusedFiles(dependency);
                removed.produce(new RemovedResourceBuildItem(dependency.getKey(), files));
            }
        }
    }

    @BuildStep
    void serveScopedLibraries(CurateOutcomeBuildItem application,
            BuildProducer<GeneratedStaticResourceBuildItem> resources) {
        for (ResolvedDependency dependency : application.getApplicationModel().getRuntimeDependencies()) {
            if (LOADED_FILES.containsKey(libraryKey(dependency)) && isScoped(dependency)) {
                versionlessFiles(dependency).forEach(
                        (endpoint, content) -> resources.produce(new GeneratedStaticResourceBuildItem(endpoint, content)));
            }
        }
    }

    /** The content of the files the console keeps, by the address a page uses, which has no version. */
    static Map<String, byte[]> versionlessFiles(ResolvedDependency library) {
        String root = staticPrefix(library);
        String address = "/_static/" + scopePath(library) + library.getArtifactId() + "/";
        Set<String> kept = allFiles(library);
        kept.removeAll(unusedFiles(library));
        Map<String, byte[]> files = new TreeMap<>();
        library.getContentTree().walk(visit -> {
            String path = visit.getRelativePath("/");
            if (kept.contains(path)) {
                try {
                    files.put(address + path.substring(root.length()), Files.readAllBytes(visit.getPath()));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        });
        return files;
    }

    static Set<String> unusedFiles(ResolvedDependency library) {
        String root = staticPrefix(library);
        Set<String> loaded = LOADED_FILES.getOrDefault(libraryKey(library), Set.of());
        Set<String> unused = allFiles(library);
        unused.removeIf(path -> {
            String relative = path.substring(root.length());
            return loaded.contains(relative) || isLicense(relative);
        });
        return unused;
    }

    private static Set<String> allFiles(ResolvedDependency library) {
        String root = staticPrefix(library);
        Set<String> files = new HashSet<>();
        library.getContentTree().walk(visit -> {
            String path = visit.getRelativePath("/");
            if (path.startsWith(root) && !Files.isDirectory(visit.getPath())) {
                files.add(path);
            }
        });
        return files;
    }

    private static String libraryKey(ResolvedDependency library) {
        return library.getGroupId() + ":" + library.getArtifactId();
    }

    private static String staticPrefix(ResolvedDependency library) {
        return STATIC_FILES + scopePath(library) + library.getArtifactId() + "/" + library.getVersion() + "/";
    }

    private static boolean isScoped(ResolvedDependency library) {
        return !scopePath(library).isEmpty();
    }

    private static String scopePath(ResolvedDependency library) {
        String group = library.getGroupId();
        return group.length() > MVNPM_GROUP_PREFIX.length()
                ? group.substring(MVNPM_GROUP_PREFIX.length() + 1).replace('.', '/') + "/"
                : "";
    }

    private static boolean isLicense(String file) {
        return file.startsWith("LICENSE") || file.equals("THIRD_PARTY_NOTICES");
    }
}
