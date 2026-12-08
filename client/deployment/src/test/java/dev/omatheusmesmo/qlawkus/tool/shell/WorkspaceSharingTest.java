package dev.omatheusmesmo.qlawkus.tool.shell;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Sharing a workspace left by an older image with the run-as group: the group gets what the owner
 * already has, and nothing the owner kept private or that lies outside the workspace is touched.
 */
@DisabledOnOs(OS.WINDOWS)
class WorkspaceSharingTest {

    @TempDir
    Path directory;

    private Path workspace;
    private int group;

    @BeforeEach
    void setUp() throws IOException {
        workspace = directory(directory.resolve("workspace"), 0755);
        group = (int) Files.getAttribute(workspace, "unix:gid");
    }

    @Test
    void theGroupGetsWhatTheOwnerHasAndDirectoriesKeepTheGroup() throws IOException {
        Path project = directory(workspace.resolve("project"), 0755);
        Path text = file(project.resolve("notes.md"), 0644);
        Path script = file(project.resolve("run.sh"), 0755);
        Path readOnly = file(project.resolve("object"), 0444);
        Path written = file(project.resolve("written-by-the-file-tool"), 0660);
        Path elevated = file(project.resolve("elevated"), 04755);

        WorkspaceSharing.Result result = WorkspaceSharing.share(workspace, group, Set.of());

        assertEquals(02775, mode(workspace));
        assertEquals(02775, mode(project));
        assertEquals(0664, mode(text));
        assertEquals(0775, mode(script));
        assertEquals(0444, mode(readOnly));
        assertEquals(0660, mode(written));
        assertEquals(0775, mode(elevated));
        assertEquals(0, result.left());
    }

    @Test
    void aLinkIsNeverFollowed() throws IOException {
        Path outside = directory(directory.resolve("outside"), 0755);
        Path outsideFile = file(outside.resolve("secrets.p12"), 0644);
        Files.createSymbolicLink(workspace.resolve("to-file"), outsideFile);
        Files.createSymbolicLink(workspace.resolve("to-directory"), outside);

        WorkspaceSharing.share(workspace, group, Set.of());

        assertEquals(0755, mode(outside));
        assertEquals(0644, mode(outsideFile));
    }

    @Test
    void whatWasPrivateOrExcludedOrHardLinkedStaysAsItWas() throws IOException {
        Path privateFile = file(workspace.resolve("private-key"), 0600);
        Path privateDirectory = directory(workspace.resolve("private"), 0755);
        Path insidePrivate = file(privateDirectory.resolve("inside"), 0644);
        Files.setAttribute(privateDirectory, "unix:mode", 0700);
        Path state = directory(workspace.resolve("state"), 0755);
        Path stateFile = file(state.resolve("memory.md"), 0644);
        Path envFile = file(workspace.resolve(".qlawkus.env"), 0644);
        Path elsewhere = file(directory.resolve("elsewhere"), 0644);
        Files.createLink(workspace.resolve("hard-link"), elsewhere);

        WorkspaceSharing.share(workspace, group, Set.of(state, envFile));

        assertEquals(0600, mode(privateFile));
        assertEquals(0700, mode(privateDirectory));
        assertEquals(0644, mode(insidePrivate));
        assertEquals(0755, mode(state));
        assertEquals(0644, mode(stateFile));
        assertEquals(0644, mode(envFile));
        assertEquals(0644, mode(elsewhere));
    }

    private static Path directory(Path path, int mode) throws IOException {
        Files.createDirectory(path);
        Files.setAttribute(path, "unix:mode", mode);
        return path;
    }

    private static Path file(Path path, int mode) throws IOException {
        Files.createFile(path);
        Files.setAttribute(path, "unix:mode", mode);
        return path;
    }

    private static int mode(Path path) throws IOException {
        return (int) Files.getAttribute(path, "unix:mode", LinkOption.NOFOLLOW_LINKS) & 07777;
    }
}
