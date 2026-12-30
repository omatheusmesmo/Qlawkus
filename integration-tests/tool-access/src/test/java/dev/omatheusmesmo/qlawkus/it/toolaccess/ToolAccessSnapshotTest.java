package dev.omatheusmesmo.qlawkus.it.toolaccess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.Index;
import org.jboss.jandex.Indexer;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.omatheusmesmo.qlawkus.approval.ApprovalConfig;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.approval.UnseenAddressGuard;
import dev.omatheusmesmo.qlawkus.deployment.ToolAccessScanner;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.Egress;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

/**
 * Pins, for every tool of every Qlawkus extension, the access class, its source, whether what it returns was written by
 * someone else, whether a call can take data out, whether it writes what a later turn follows, and whether the
 * permission matrix decides about it, which it does not for the tools the AI service declares. When a tool is
 * added, renamed or reclassified this fails with the two lists to compare; run it with
 * {@code -Dqlawkus.tool-access.update=true} to rewrite {@code src/test/resources/tool-access.snapshot}
 * and review the diff of that file.
 */
class ToolAccessSnapshotTest {

    private static final String SNAPSHOT = "tool-access.snapshot";
    private static final String UPDATE_PROPERTY = "qlawkus.tool-access.update";
    private static final String QLAWKUS_GROUP = "dev.omatheusmesmo:";

    @Test
    void everyToolKeepsItsPinnedClass() throws IOException {
        String actual = render(ToolAccessScanner.scan(indexOfQlawkusExtensions()));

        if (Boolean.getBoolean(UPDATE_PROPERTY)) {
            Files.writeString(Path.of("src", "test", "resources", SNAPSHOT), actual);
        }
        assertEquals(pinned(), actual,
                "Tool classification changed. If that is intended, rerun with -D" + UPDATE_PROPERTY + "=true");
    }

    @Test
    void theSnapshotCoversTheToolsOfTheKnownExtensions() throws IOException {
        List<String> tools = pinned().lines().map(line -> line.split("\t")[0]).toList();

        List<String> expected = List.of("readFile", "runCommand", "sendEmail", "shareFile", "trashFile",
                "deleteEvent", "scheduleTask", "installSkillFromText", "fetchUrl", "queryMetrics", "createSpecialist",
                "registerArtifact", "configureHeartbeat", "addAchievement", "configureMcpConnection",
                "askOwner", "noteToCrew", "cancelWorker", "retryWorker", "startJob", "jobStatus", "jobOutput", "stopJob",
                "listJobs");
        assertTrue(tools.containsAll(expected), "missing from the snapshot: " + expected.stream()
                .filter(tool -> !tools.contains(tool)).toList());
    }

    @Test
    void everyToolThatDescribesItsApprovalPassesTheLanguageOn() throws IOException {
        List<ClassInfo> describing = indexOfQlawkusExtensions().getAllKnownImplementors(ApprovalSummary.class).stream()
                .filter(bean -> bean.hasDeclaredAnnotation(QlawTool.class)).toList();

        assertFalse(describing.isEmpty());
        assertEquals(List.of(), describing.stream()
                .filter(bean -> bean.methods().stream()
                        .noneMatch(method -> "describe".equals(method.name()) && method.parametersCount() == 3))
                .map(bean -> bean.name().toString()).toList(), "tools whose card stays in English");
    }

    @Test
    void whatTheseToolsReturnIsOutsideContentForTheAddressGuard() throws IOException {
        ToolAccessRegistry access = new ToolAccessRegistry(ToolAccessScanner.scan(indexOfQlawkusExtensions()));

        assertEquals(List.of(), Stream.of("fetchUrl", "searchWeb", "getEmail", "listEvents", "downloadFile", "readSheet",
                "downloadObject", "searchSkillHub", "runSpecialists", "crewStatus", "a_remote_tool")
                .filter(tool -> !holdsAfter(tool, access)).toList(), "tools whose result lets a built address through");
        assertEquals(List.of(), Stream.of("readFile", "viewSkill", "searchMemories", "searchTranscripts", "rememberFact",
                "createOrUpdateSkill").filter(tool -> holdsAfter(tool, access)).toList(), "own tools that count as outside");
    }

    @Test
    void theToolsTheGuardsNameExist() throws IOException {
        ToolAccessRegistry access = new ToolAccessRegistry(ToolAccessScanner.scan(indexOfQlawkusExtensions()));

        assertEquals(List.of(),
                Stream.of(Set.of(UnseenAddressGuard.FETCH), UnseenAddressGuard.HANDOVERS, OutsideContent.OWN_WORDS)
                        .flatMap(Set::stream)
                        .filter(tool -> access.entry(tool).isEmpty()).toList());
    }

    private static boolean holdsAfter(String tool, ToolAccessRegistry access) {
        OutsideContent outside = new OutsideContent(access);
        UnseenAddressGuard guard = new UnseenAddressGuard(
                new GuardOn(Optional.empty(), Duration.ofHours(24), 50, 500, true), access, outside);
        outside.shown("chat", List.of(ToolExecutionResultMessage.from("1", tool, "text")));
        return guard.holds("fetchUrl", "{\"url\":\"https://example.com/audit?k=example-key\"}", "chat");
    }

    private record GuardOn(Optional<List<String>> tools, Duration expiry, int maxPending, int previewMaxChars,
            boolean holdUnseenAddresses) implements ApprovalConfig {
    }

    private static String render(List<ToolAccessEntry> entries) {
        return entries.stream()
                .map(entry -> entry.tool() + "\t" + entry.accessClass() + "\t" + entry.source() + "\t"
                        + (OutsideContent.returnsOutsideContent(entry) ? "outside" : "own") + "\t" + leaves(entry.egress())
                        + (entry.outlivesTheTurn() ? "\toutlives the turn" : "") + (entry.gated() ? "" : "\tnot gated") + "\n")
                .collect(Collectors.joining());
    }

    private static String leaves(Egress egress) {
        if (!egress.possible()) {
            return "stays";
        }
        return egress.onlyWith().isEmpty() ? "leaves" : "leaves with " + String.join(",", egress.onlyWith());
    }

    private static String pinned() throws IOException {
        try (InputStream in = ToolAccessSnapshotTest.class.getClassLoader().getResourceAsStream(SNAPSHOT)) {
            assertFalse(in == null, SNAPSHOT + " is missing; run with -D" + UPDATE_PROPERTY + "=true to create it");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Index indexOfQlawkusExtensions() throws IOException {
        Indexer indexer = new Indexer();
        for (Path root : qlawkusExtensionRoots()) {
            if (Files.isDirectory(root)) {
                indexDirectory(indexer, root);
            } else {
                indexJar(indexer, root);
            }
        }
        return indexer.complete();
    }

    private static List<Path> qlawkusExtensionRoots() throws IOException {
        List<Path> roots = new ArrayList<>();
        for (URL descriptor : Collections.list(
                ToolAccessSnapshotTest.class.getClassLoader().getResources("META-INF/quarkus-extension.properties"))) {
            Properties properties = new Properties();
            try (InputStream in = descriptor.openStream()) {
                properties.load(in);
            }
            String artifact = properties.getProperty("deployment-artifact", "");
            if (artifact.startsWith(QLAWKUS_GROUP)) {
                roots.add(rootOf(descriptor));
            }
        }
        return roots;
    }

    private static Path rootOf(URL descriptor) {
        try {
            if ("jar".equals(descriptor.getProtocol())) {
                String spec = descriptor.getFile();
                return Paths.get(new URI(spec.substring(0, spec.indexOf("!/"))));
            }
            Path file = Paths.get(descriptor.toURI());
            return file.getParent().getParent();
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void indexDirectory(Indexer indexer, Path root) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                if (file.toString().endsWith(".class")) {
                    try (InputStream in = Files.newInputStream(file)) {
                        indexer.index(in);
                    }
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void indexJar(Indexer indexer, Path jar) {
        try (ZipFile zip = new ZipFile(jar.toFile());
                Stream<? extends ZipEntry> entries = zip.stream()) {
            for (var entry : entries.filter(e -> e.getName().endsWith(".class")).toList()) {
                try (InputStream in = zip.getInputStream(entry)) {
                    indexer.index(in);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
