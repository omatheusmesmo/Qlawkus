package dev.omatheusmesmo.qlawkus.console.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.console.ConsoleResource;
import io.quarkus.maven.dependency.ResolvedDependency;
import io.quarkus.maven.dependency.ResolvedDependencyBuilder;
import io.quarkus.paths.PathTree;

/**
 * Reads the real jars. A test run serves a removed file, because Quarkus takes it out only when it packages the
 * application, so a page that names a file the console does not keep would fail nowhere but in production.
 */
class WebLibraryProcessorTest {

    private static final Pattern REFERENCE = Pattern.compile("/_static/([\\w./-]+)");
    private static final Pattern LICENSE = Pattern.compile("(?:.+/)?(LICENSE.*|THIRD_PARTY_NOTICES)");

    @Test
    void theOnlyScriptsKeptAreTheOnesAConsolePageLoads() throws Exception {
        Set<String> kept = new TreeSet<>();
        for (String library : WebLibraryProcessor.LOADED_FILES.keySet()) {
            kept.addAll(keptFiles(library));
        }
        kept.removeIf(file -> LICENSE.matcher(file).matches());

        Set<String> referenced = referencedByTheConsole();
        assertFalse(referenced.isEmpty());
        assertEquals(referenced, kept);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "org.mvnpm:mermaid",
            "org.mvnpm:dompurify",
            "org.mvnpm:marked",
            "org.mvnpm.at.xterm:xterm",
            "org.mvnpm.at.xterm:addon-fit" })
    void aLibraryKeepsItsLicense(String library) {
        String license = staticPath(library) + "/LICENSE";
        assertTrue(keptFiles(library).contains(license), keptFiles(library).toString());
    }

    @ParameterizedTest
    @ValueSource(strings = { "org.mvnpm.at.xterm:xterm", "org.mvnpm.at.xterm:addon-fit" })
    void aScopedLibraryIsPublishedAtTheAddressThePagesUse(String library) {
        Map<String, byte[]> published = WebLibraryProcessor.versionlessFiles(dependency(library));

        assertEquals(keptFiles(library),
                published.keySet().stream().map(address -> address.substring("/_static/".length()))
                        .collect(Collectors.toCollection(TreeSet::new)));
        assertTrue(published.values().stream().allMatch(content -> content.length > 0));
    }

    /** The files of a library that stay, without the version directory, as a page names them. */
    private static Set<String> keptFiles(String library) {
        ResolvedDependency dependency = dependency(library);
        Set<String> files = new TreeSet<>();
        dependency.getContentTree().walk(visit -> {
            String path = visit.getRelativePath("/");
            if (path.startsWith("META-INF/resources/") && !Files.isDirectory(visit.getPath())) {
                files.add(path);
            }
        });
        files.removeAll(WebLibraryProcessor.unusedFiles(dependency));
        String version = "/" + dependency.getVersion() + "/";
        return files.stream()
                .map(path -> path.substring("META-INF/resources/_static/".length()).replace(version, "/"))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static ResolvedDependency dependency(String library) {
        int colon = library.indexOf(':');
        String group = library.substring(0, colon);
        String artifact = library.substring(colon + 1);
        String segment = "/" + group.replace('.', '/') + "/" + artifact + "/";
        Path jar = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(Path::of)
                .filter(path -> path.toString().replace(File.separatorChar, '/').contains(segment))
                .findFirst()
                .orElseThrow();
        return ResolvedDependencyBuilder.newInstance()
                .setGroupId(group)
                .setArtifactId(artifact)
                .setVersion(jar.getParent().getFileName().toString())
                .setResolvedPath(jar)
                .setRuntimeCp()
                .build();
    }

    private static String staticPath(String library) {
        int colon = library.indexOf(':');
        String group = library.substring(0, colon);
        String artifact = library.substring(colon + 1);
        String scope = group.length() > "org.mvnpm".length()
                ? group.substring("org.mvnpm.".length()).replace('.', '/') + "/"
                : "";
        return scope + artifact;
    }

    private static Set<String> referencedByTheConsole() throws URISyntaxException {
        Path console = Path.of(ConsoleResource.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Set<String> references = new TreeSet<>();
        PathTree.ofDirectoryOrArchive(console).walk(visit -> {
            String path = visit.getRelativePath("/");
            if (path.endsWith(".html") || path.endsWith(".js")) {
                Matcher matcher = REFERENCE.matcher(read(visit.getPath()));
                while (matcher.find()) {
                    references.add(matcher.group(1));
                }
            }
        });
        return references;
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
