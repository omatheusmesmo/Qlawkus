package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.config.FileConfig;
import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import dev.omatheusmesmo.qlawkus.dto.FileEntry;
import dev.omatheusmesmo.qlawkus.dto.FileResult;
import dev.omatheusmesmo.qlawkus.dto.SecurityResult;
import io.quarkus.runtime.configuration.DurationConverter;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;

/**
 * A command the agent runs can create symbolic links inside the workspace, and the file tools run in the
 * agent's process with the agent's rights. None of them may follow a link out of the workspace: not to a
 * file, not to a directory, and not to a path that does not exist yet beneath a linked directory.
 */
@DisabledOnOs(OS.WINDOWS)
class WorkspaceSymlinkEscapeTest {

    static final String OUTSIDE_SECRET = "outside-secret-content";

    @TempDir
    Path base;

    private Path workspace;
    private Path outside;
    private WorkspaceConfinement confinement;
    private FileConfig fileConfig;

    @BeforeEach
    void setUp() throws Exception {
        workspace = Files.createDirectories(base.resolve("workspace")).toRealPath();
        outside = Files.createDirectories(base.resolve("outside")).toRealPath();
        Files.writeString(outside.resolve("secret.txt"), OUTSIDE_SECRET);
        Files.createSymbolicLink(workspace.resolve("link-file"), outside.resolve("secret.txt"));
        Files.createSymbolicLink(workspace.resolve("link-dir"), outside);
        Files.createSymbolicLink(workspace.resolve("dangling"), outside.resolve("not-yet-there.txt"));
        Files.createDirectories(workspace.resolve("real"));
        confinement = new WorkspaceConfinement();
        confinement.workspaceRoot = workspace.toString();
        confinement.restrictToWorkspace = true;
        fileConfig = mock(FileConfig.class);
        when(fileConfig.maxReadSize()).thenReturn(5L * 1024 * 1024);
        when(fileConfig.maxWriteSize()).thenReturn(10L * 1024 * 1024);
        when(fileConfig.encoding()).thenReturn("UTF-8");
        FileConfig.Read read = mock(FileConfig.Read.class);
        when(read.maxLinesPerPage()).thenReturn(2000);
        when(read.maxLineLength()).thenReturn(2000);
        when(fileConfig.read()).thenReturn(read);
        FileConfig.Edit edit = mock(FileConfig.Edit.class);
        when(edit.enabled()).thenReturn(true);
        when(edit.maxDiffChars()).thenReturn(4000);
        when(fileConfig.edit()).thenReturn(edit);
        FileConfig.Patch patch = mock(FileConfig.Patch.class);
        when(patch.enabled()).thenReturn(true);
        when(fileConfig.patch()).thenReturn(patch);
    }

    private FileTool fileTool() {
        FileTool tool = new FileTool();
        tool.fileConfig = fileConfig;
        tool.workspaceConfinement = confinement;
        tool.init();
        return tool;
    }

    private FileEditTool editTool() {
        FileEditTool tool = new FileEditTool();
        tool.config = fileConfig;
        tool.confinement = confinement;
        return tool;
    }

    private ApplyPatchTool patchTool() {
        ApplyPatchTool tool = new ApplyPatchTool();
        tool.config = fileConfig;
        tool.confinement = confinement;
        return tool;
    }

    private void assertBlocked(String path) {
        SecurityResult result = confinement.check(workspace.resolve(path).toString());
        assertTrue(result.blocked(), path + " must be refused: " + result);
        SecurityResult relative = confinement.check(path);
        assertTrue(relative.blocked(), path + " (relative) must be refused: " + relative);
    }

    @Test
    void aLinkToAFileOutsideIsRefused() {
        assertBlocked("link-file");
    }

    @Test
    void aLinkToADirectoryOutsideAndAnythingBeneathItIsRefused() {
        assertBlocked("link-dir");
        assertBlocked("link-dir/secret.txt");
    }

    @Test
    void aPathThatDoesNotExistYetBeneathALinkedDirectoryIsRefused() {
        assertBlocked("link-dir/new-file.txt");
        assertBlocked("link-dir/a/b/c/new-file.txt");
    }

    @Test
    void aDanglingLinkToAFileOutsideIsRefused() {
        assertBlocked("dangling");
    }

    @Test
    void dotDotAfterALinkIsResolvedTheWayTheFilesystemDoes() {
        assertBlocked("link-dir/..");
        assertEquals(workspace.resolve("real"), confinement.resolveCanonical("link-dir/../workspace/real"));
    }

    @Test
    void aNewPathInsideTheWorkspaceIsStillAllowed() {
        assertFalse(confinement.check(workspace.resolve("real/new/deep/file.txt").toString()).blocked());
        assertFalse(confinement.check("real/new/file.txt").blocked());
        assertFalse(confinement.check("real/../real/other.txt").blocked());
        assertTrue(confinement.check("real/../../outside/x").blocked());
    }

    @Test
    void relativePathsAreResolvedAgainstTheWorkspaceNotTheProcessDirectory() {
        assertEquals(workspace.resolve("real/new.txt"), confinement.resolveCanonical("real/new.txt"));
    }

    @Test
    void readFileRefusesEveryEscape() {
        FileTool tool = fileTool();

        for (String path : List.of("link-file", "link-dir/secret.txt", "dangling")) {
            FileResult result = tool.readFile(path);
            assertFalse(result.success(), path);
            assertFalse(String.valueOf(result.content()).contains(OUTSIDE_SECRET), path);
        }
    }

    @Test
    void writeFileNeverWritesOutside() throws Exception {
        FileTool tool = fileTool();

        assertFalse(tool.writeFile("link-dir/new-file.txt", "x").success());
        assertFalse(tool.writeFile("link-dir/sub/new-file.txt", "x").success());
        assertFalse(tool.writeFile("dangling", "x").success());
        assertFalse(tool.writeFile("link-file", "overwritten").success());

        assertFalse(Files.exists(outside.resolve("new-file.txt")));
        assertFalse(Files.exists(outside.resolve("sub")));
        assertFalse(Files.exists(outside.resolve("not-yet-there.txt")));
        assertEquals(OUTSIDE_SECRET, Files.readString(outside.resolve("secret.txt")));
    }

    @Test
    void writeFileStillWorksInsideAndCreatesParents() throws Exception {
        assertTrue(fileTool().writeFile("real/nested/file.txt", "inside").success());

        assertEquals("inside", Files.readString(workspace.resolve("real/nested/file.txt")));
    }

    @Test
    void listFilesMakeDirectoryAndDeleteFileRefuseEveryEscape() throws Exception {
        FileTool tool = fileTool();
        Files.writeString(outside.resolve("victim.txt"), "keep");

        List<FileEntry> listing = tool.listFiles("link-dir");
        assertTrue(listing.stream().allMatch(entry -> entry.name().startsWith("ERROR")), listing.toString());
        assertFalse(tool.makeDirectory("link-dir/created").success());
        assertFalse(Files.exists(outside.resolve("created")));
        assertFalse(tool.deleteFile("link-dir/victim.txt").success());
        assertFalse(tool.deleteFile("link-file").success());

        assertTrue(Files.exists(outside.resolve("victim.txt")));
        assertTrue(Files.exists(outside.resolve("secret.txt")));
    }

    @Test
    void editFileRefusesALinkedFile() throws Exception {
        FileResult result = editTool().editFile("link-file", OUTSIDE_SECRET, "changed");

        assertFalse(result.success());
        assertEquals(OUTSIDE_SECRET, Files.readString(outside.resolve("secret.txt")));
    }

    @Test
    void applyPatchRefusesEveryEscapeForAddUpdateDeleteAndMove() throws Exception {
        Files.writeString(outside.resolve("victim.txt"), "keep");
        Files.writeString(workspace.resolve("real/own.txt"), "own");
        ApplyPatchTool tool = patchTool();

        assertFalse(tool.applyPatch("Begin Patch\nAdd File: link-dir/new.txt\nx\nEnd Patch\n").success());
        assertFalse(tool.applyPatch("Begin Patch\nAdd File: link-dir/a/b/new.txt\nx\nEnd Patch\n").success());
        assertFalse(tool.applyPatch("Begin Patch\nAdd File: dangling\nx\nEnd Patch\n").success());
        assertFalse(tool.applyPatch("Begin Patch\nUpdate File: link-file\n<<<SEARCH\n" + OUTSIDE_SECRET
                + "\n===\nchanged\n>>>\nEnd Patch\n").success());
        assertFalse(tool.applyPatch("Begin Patch\nDelete File: link-dir/victim.txt\nEnd Patch\n").success());
        assertFalse(tool.applyPatch("Begin Patch\nMove File: real/own.txt\nTo: link-dir/moved.txt\nEnd Patch\n").success());
        assertFalse(tool.applyPatch("Begin Patch\nMove File: link-dir/victim.txt\nTo: real/taken.txt\nEnd Patch\n").success());

        assertFalse(Files.exists(outside.resolve("new.txt")));
        assertFalse(Files.exists(outside.resolve("a")));
        assertFalse(Files.exists(outside.resolve("not-yet-there.txt")));
        assertFalse(Files.exists(outside.resolve("moved.txt")));
        assertFalse(Files.exists(workspace.resolve("real/taken.txt")));
        assertEquals(OUTSIDE_SECRET, Files.readString(outside.resolve("secret.txt")));
        assertEquals("keep", Files.readString(outside.resolve("victim.txt")));
        assertEquals("own", Files.readString(workspace.resolve("real/own.txt")));
    }

    @Test
    void applyPatchStillWorksInsideTheWorkspace() throws Exception {
        FileResult result = patchTool().applyPatch("Begin Patch\nAdd File: real/fresh/new.txt\nhello\nEnd Patch\n");

        assertTrue(result.success(), result.error());
        assertEquals("hello", Files.readString(workspace.resolve("real/fresh/new.txt")).strip());
    }

    /**
     * A command running at the same time can point a link elsewhere right after the check. What was checked is what must be
     * used, so the swap changes nothing for the call in progress.
     */
    @Test
    void aLinkSwappedRightAfterTheCheckIsNotFollowed() throws Exception {
        Path alias = Files.createSymbolicLink(workspace.resolve("alias"), workspace.resolve("real"));
        Files.writeString(workspace.resolve("real/secret.txt"), "inside");
        Files.writeString(outside.resolve("victim.txt"), "keep");
        confinement = new WorkspaceConfinement() {
            @Override
            public ConfinedPath confine(String name) {
                ConfinedPath confined = super.confine(name);
                pointTo(alias, outside);
                return confined;
            }
        };
        confinement.workspaceRoot = workspace.toString();
        confinement.restrictToWorkspace = true;

        assertEquals("inside", swapped(alias, () -> fileTool().readFile("alias/secret.txt")).content());
        assertTrue(swapped(alias, () -> fileTool().writeFile("alias/written.txt", "x")).success());
        assertTrue(swapped(alias, () -> fileTool().makeDirectory("alias/made")).success());
        assertFalse(swapped(alias, () -> fileTool().deleteFile("alias/victim.txt")).success());
        assertTrue(swapped(alias, () -> patchTool()
                .applyPatch("Begin Patch\nAdd File: alias/patched.txt\nx\nEnd Patch\n")).success());

        assertEquals("keep", Files.readString(outside.resolve("victim.txt")));
        for (String name : List.of("written.txt", "made", "patched.txt")) {
            assertFalse(Files.exists(outside.resolve(name)), name);
            assertTrue(Files.exists(workspace.resolve("real").resolve(name)), name);
        }
    }

    private FileResult swapped(Path alias, Supplier<FileResult> call) {
        pointTo(alias, workspace.resolve("real"));
        return call.get();
    }

    private static void pointTo(Path link, Path target) {
        try {
            Files.delete(link);
            Files.createSymbolicLink(link, target);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void aWorkspaceConfiguredThroughALinkAcceptsNamesSpelledEitherWay() throws Exception {
        Path configured = Files.createSymbolicLink(base.resolve("configured"), workspace);
        confinement.workspaceRoot = configured.toString();

        assertEquals(workspace.resolve("real/a.txt"), confinement.confine(configured + "/real/a.txt").path());
        assertEquals(workspace.resolve("real/a.txt"), confinement.confine(workspace + "/real/a.txt").path());
        assertTrue(confinement.confine(configured + "/link-dir/a.txt").blocked());
    }

    @Test
    void withTheRestrictionOffEveryPathIsResolvedAndAllowed() {
        confinement.restrictToWorkspace = false;

        assertEquals(outside.resolve("secret.txt"), confinement.confine("link-file").path());
        assertEquals(outside, confinement.confine(outside.toString()).path());
    }

    @Test
    void globAndGrepNeverListOrReadThroughALink() throws Exception {
        Files.writeString(workspace.resolve("real/own.txt"), "own " + OUTSIDE_SECRET.substring(0, 7));
        GlobTool glob = new GlobTool(confinement, shellConfig());
        GrepTool grep = new GrepTool(confinement, shellConfig(), fileConfig);

        String listed = glob.globFiles("**/*.txt", null, null);
        String escapedGlob = glob.globFiles("**/*.txt", "link-dir", null);
        String found = grep.grepFiles("outside-secret", null, null, null, null, 0, null);
        String escapedGrep = grep.grepFiles("outside-secret", "link-file", null, null, null, 0, null);

        assertEquals("real/own.txt", listed);
        assertTrue(escapedGlob.startsWith("Error"), escapedGlob);
        assertFalse(found.contains("secret.txt"), found);
        assertFalse(escapedGrep.contains(OUTSIDE_SECRET), escapedGrep);
        assertTrue(escapedGrep.startsWith("Error"), escapedGrep);
    }

    private ShellConfig shellConfig() {
        SmallRyeConfig config = new SmallRyeConfigBuilder().withMapping(ShellConfig.class).withMapping(FileConfig.class)
                .withConverter(Duration.class, 100, new DurationConverter())
                .build();
        return config.getConfigMapping(ShellConfig.class);
    }
}
