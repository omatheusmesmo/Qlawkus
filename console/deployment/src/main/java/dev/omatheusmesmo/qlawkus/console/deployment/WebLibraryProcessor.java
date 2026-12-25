package dev.omatheusmesmo.qlawkus.console.deployment;

import java.nio.file.Files;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.RemovedResourceBuildItem;
import io.quarkus.deployment.pkg.builditem.CurateOutcomeBuildItem;
import io.quarkus.maven.dependency.ResolvedDependency;

/**
 * Packages only the files the console loads from its JavaScript libraries. An npm artifact also ships source
 * maps and several builds of the same library, and a native image bundles every file under
 * {@code META-INF/resources}: for Mermaid that is 130 MB, of which the console loads 6 MB.
 *
 * <p>
 * Dev mode and {@code @QuarkusTest} still serve a removed file, so a page that needs another one must add it
 * to {@link #LOADED_FILES}.
 */
class WebLibraryProcessor {

    private static final String GROUP_ID = "org.mvnpm";
    private static final String STATIC_FILES = "META-INF/resources/_static/";

    /** The file a page loads, by library, relative to the version directory. */
    static final Map<String, String> LOADED_FILES = Map.of(
            "mermaid", "dist/mermaid.min.js",
            "dompurify", "dist/purify.min.js",
            "marked", "lib/marked.umd.js");

    @BuildStep
    void removeUnusedFiles(CurateOutcomeBuildItem application, BuildProducer<RemovedResourceBuildItem> removed) {
        for (ResolvedDependency dependency : application.getApplicationModel().getRuntimeDependencies()) {
            if (GROUP_ID.equals(dependency.getGroupId()) && LOADED_FILES.containsKey(dependency.getArtifactId())) {
                removed.produce(new RemovedResourceBuildItem(dependency.getKey(), unusedFiles(dependency)));
            }
        }
    }

    static Set<String> unusedFiles(ResolvedDependency library) {
        String root = STATIC_FILES + library.getArtifactId() + "/" + library.getVersion() + "/";
        String loaded = root + LOADED_FILES.get(library.getArtifactId());
        Set<String> unused = new HashSet<>();
        library.getContentTree().walk(visit -> {
            String path = visit.getRelativePath("/");
            if (path.startsWith(root) && !path.equals(loaded) && !isLicense(path.substring(root.length()))
                    && !Files.isDirectory(visit.getPath())) {
                unused.add(path);
            }
        });
        return unused;
    }

    private static boolean isLicense(String file) {
        return file.startsWith("LICENSE") || file.equals("THIRD_PARTY_NOTICES");
    }
}
