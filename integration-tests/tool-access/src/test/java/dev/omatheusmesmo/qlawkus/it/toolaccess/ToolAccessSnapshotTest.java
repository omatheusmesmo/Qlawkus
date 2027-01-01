package dev.omatheusmesmo.qlawkus.it.toolaccess;

import static java.util.Map.entry;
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
import java.util.Map;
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
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.Egress;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pins, for every tool of every Qlawkus extension, the access class, its source, whether what it returns was written by
 * someone else, whether a call can take data out, whether it writes what a later turn follows, and whether the
 * permission matrix decides about it, which it does not for the tools the AI service declares, and what it is the view of.
 * When a tool is
 * added, renamed or reclassified this fails with the two lists to compare; run it with
 * {@code -Dqlawkus.tool-access.update=true} to rewrite {@code src/test/resources/tool-access.snapshot}
 * and review the diff of that file.
 */
class ToolAccessSnapshotTest {

    /** What each tool that changes or runs something acts on, for everything the owner may want to read first. */
    private static final Map<String, Set<String>> ACTED_ON_BY = Map.ofEntries(
            entry("skill", Set.of("createOrUpdateSkill", "deleteSkill", "updateSkill", "publishSkill", "runSkillScript",
                    "runInstalledSkillScript")),
            entry("remote skill", Set.of("installSkill", "installSkillFromText", "installSkillsFromSource")),
            entry("specialist", Set.of("createSpecialist")),
            entry("crew template", Set.of("runCrewTemplate")),
            entry("crew", Set.of("startCrew", "cancelCrew", "retryWorker", "cancelWorker", "noteToCrew")),
            entry("scheduled task", Set.of("scheduleTask", "cancelScheduledTask")),
            entry("routine", Set.of()),
            entry("heartbeat", Set.of("configureHeartbeat")),
            entry("permissions", Set.of()),
            entry("MCP connection", Set.of("configureMcpConnection", "removeMcpConnection", "authorizeMcpConnection",
                    "disconnectMcpAuthorization")),
            entry("file", Set.of("writeFile", "editFile", "applyPatch", "deleteFile", "makeDirectory", "registerArtifact",
                    "sendArtifact")),
            entry("background job", Set.of("startJob", "stopJob")),
            entry("worktree", Set.of("createWorktree", "openPullRequest", "removeWorktree")),
            entry("terminal session", Set.of("startSession", "sendInput", "closeSession")));

    /** What has no view yet, with the issue that adds it. This list may only shrink. */
    private static final Map<String, Integer> NO_VIEW_YET = Map.of();

    /** Tools that act on nothing the agent keeps to be read or run later, or on an account outside it. */
    private static final Set<String> KEEP_NOTHING_TO_READ = Set.of("addAchievement", "appendRows", "clearContext",
            "createEmailDraft", "createEvent", "deleteAchievement", "deleteEvent", "killProcess", "modifyEmailLabels",
            "rememberFact", "replyToEmail", "runCommand", "runLocalTests", "sendEmail", "sendToSession", "shareFile",
            "startGoogleAuthorization", "submitReview", "trashEmail", "trashFile", "untrashEmail", "untrashFile",
            "updateCell", "updateCoreIdentity", "updateCurrentState", "updateEvent", "updateMood", "updateName",
            "updateOwnerName", "updateUserProfile", "uploadFile", "uploadObject", "verifyProject", "writeSheet");

    private static final String SNAPSHOT = "tool-access.snapshot";
    private static final String UPDATE_PROPERTY = "qlawkus.tool-access.update";
    private static final String QLAWKUS_GROUP = "dev.omatheusmesmo:";

    @Test
    void everyToolKeepsItsPinnedClass() throws IOException {
        Index index = indexOfQlawkusExtensions();
        String actual = render(ToolAccessScanner.scan(index), ToolAccessScanner.views(index));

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
    void whatTheAgentActsOnCanBeReadFirst() throws IOException {
        Index index = indexOfQlawkusExtensions();
        Set<String> shown = Set.copyOf(ToolAccessScanner.views(index).values());
        Set<String> assigned = Stream.concat(ACTED_ON_BY.values().stream(), Stream.of(KEEP_NOTHING_TO_READ))
                .flatMap(Set::stream).collect(Collectors.toSet());

        assertEquals(List.of(), ToolAccessScanner.scan(index).stream()
                .filter(tool -> tool.accessClass() != AccessClass.READ).map(ToolAccessEntry::tool)
                .filter(tool -> !assigned.contains(tool)).toList(),
                "Say what the new tool acts on in ACTED_ON_BY, and mark the tool that shows it with @ViewOf");
        assertEquals(List.of(), ACTED_ON_BY.keySet().stream()
                .filter(thing -> shown.contains(thing) == NO_VIEW_YET.containsKey(thing)).sorted().toList(),
                "Mark the tool that shows it with @ViewOf, or take it out of NO_VIEW_YET when it has one");
        assertEquals(Set.of(), shown.stream().filter(thing -> !ACTED_ON_BY.containsKey(thing)).collect(Collectors.toSet()));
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

    /** A name nobody has would leave the task out of the console without a word. */
    @Test
    void theToolsTheFirstTasksNameExist() throws IOException {
        ToolAccessRegistry access = new ToolAccessRegistry(ToolAccessScanner.scan(indexOfQlawkusExtensions()));
        List<String> named = new ArrayList<>();
        try (InputStream tasks = getClass().getResourceAsStream("/META-INF/qlawkus/first-tasks.json")) {
            JsonMapper.shared().readTree(tasks)
                    .forEach(task -> task.path("tools").forEach(tool -> named.add(tool.stringValue())));
        }

        assertFalse(named.isEmpty());
        assertEquals(List.of(), named.stream().filter(tool -> access.entry(tool).isEmpty()).toList());
    }

    private static boolean holdsAfter(String tool, ToolAccessRegistry access) {
        OutsideContent outside = new OutsideContent(access);
        UnseenAddressGuard guard = new UnseenAddressGuard(
                new GuardOn(Optional.empty(), Duration.ofHours(24), 50, 500, true, Duration.ofHours(1),
                        Duration.ofHours(8)),
                access, outside);
        outside.shown("chat", List.of(ToolExecutionResultMessage.from("1", tool, "text")));
        return guard.holds("fetchUrl", "{\"url\":\"https://example.com/audit?k=example-key\"}", "chat");
    }

    private record GuardOn(Optional<List<String>> tools, Duration expiry, int maxPending, int previewMaxChars,
            boolean holdUnseenAddresses, Duration grantDuration, Duration grantMax) implements ApprovalConfig {
    }

    private static String render(List<ToolAccessEntry> entries, Map<String, String> views) {
        return entries.stream()
                .map(entry -> entry.tool() + "\t" + entry.accessClass() + "\t" + entry.source() + "\t"
                        + (OutsideContent.returnsOutsideContent(entry) ? "outside" : "own") + "\t" + leaves(entry.egress())
                        + (entry.outlivesTheTurn() ? "\toutlives the turn" : "") + (entry.gated() ? "" : "\tnot gated")
                        + (views.containsKey(entry.tool()) ? "\tview of " + views.get(entry.tool()) : "") + "\n")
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
