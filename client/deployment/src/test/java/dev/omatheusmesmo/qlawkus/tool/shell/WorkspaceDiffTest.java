package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.WorkspaceDiffView;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceFileChange;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceFileChange.Status;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceDiff.Outcome;

@DisabledOnOs(OS.WINDOWS)
class WorkspaceDiffTest {

    private static final String TOKEN = "ghp_" + "a1b2c3d4".repeat(5);

    @TempDir
    Path directory;

    private Path workspace;
    private RunAsShellFixture fixture;

    @BeforeEach
    void setUp() throws IOException {
        workspace = Files.createDirectories(directory.resolve("workspace")).toRealPath();
        fixture = new RunAsShellFixture(workspace);
    }

    private WorkspaceDiff diff() {
        return diff(RunAsLauncher.disabled(), WorkspaceDiff.Limits.DEFAULT);
    }

    private WorkspaceDiff diff(RunAsLauncher launcher, WorkspaceDiff.Limits limits) {
        return new WorkspaceDiff(fixture.confinement, launcher,
                new SecretRedactor(fixture.childEnvironment(launcher)), limits);
    }

    private static void git(Path repository, String... arguments) throws IOException {
        assertEquals(0, gitExit(repository, arguments), List.of(arguments).toString());
    }

    private static int gitExit(Path repository, String... arguments) throws IOException {
        List<String> command = new ArrayList<>(List.of("git", "-c", "user.name=Example", "-c",
                "user.email=example@example.com", "-c", "commit.gpgsign=false"));
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command).directory(repository.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().put("GIT_CONFIG_GLOBAL", "/dev/null");
        builder.environment().put("GIT_CONFIG_NOSYSTEM", "1");
        return builder.start().onExit().join().exitValue();
    }

    private static Path repository(Path directory, Map<String, String> committed) throws IOException {
        Files.createDirectories(directory);
        git(directory, "init", "-q");
        for (Map.Entry<String, String> file : committed.entrySet()) {
            Files.writeString(directory.resolve(file.getKey()), file.getValue());
        }
        git(directory, "add", "-A");
        git(directory, "commit", "-q", "--allow-empty", "-m", "init");
        return directory;
    }

    private static WorkspaceDiffView found(Outcome outcome) {
        return assertInstanceOf(Outcome.Found.class, outcome, outcome.toString()).view();
    }

    private static Map<String, WorkspaceFileChange> byPath(WorkspaceDiffView view) {
        return view.files().stream().collect(Collectors.toMap(WorkspaceFileChange::path, change -> change));
    }

    private static Path script(Path path, Path marker) throws IOException {
        Files.writeString(path, "#!/bin/sh\necho run >> '" + marker + "'\ncat \"$1\" 2>/dev/null\n");
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxr-xr-x"));
        return path;
    }

    @Test
    void theRepositoriesUnderTheWorkspaceAreListedAndALinkOutIsNotFollowed() throws IOException {
        repository(workspace.resolve("one"), Map.of());
        repository(workspace.resolve("group/two"), Map.of());
        repository(workspace.resolve("a/b/c/d/e/six"), Map.of());
        Files.createDirectories(workspace.resolve("plain"));
        Path outside = repository(directory.resolve("outside"), Map.of());
        Files.createSymbolicLink(workspace.resolve("link"), outside);

        assertEquals(List.of("a/b/c/d/e/six", "group/two", "one"), diff().repositories().repositories());
    }

    @Test
    void everyKindOfChangeComesWithItsStatusAndPatchAndTheIndexIsLeftAlone() throws IOException {
        Path repo = repository(workspace.resolve("repo"),
                Map.of("edited.txt", "one\n", "gone.txt", "bye\n", "old.txt", "same\ncontent\nhere\n", "kind", "file\n",
                        "touched.txt", "same\n"));
        Files.writeString(repo.resolve("edited.txt"), "one\ntwo\n");
        Files.delete(repo.resolve("gone.txt"));
        git(repo, "mv", "old.txt", "new name.txt");
        Files.delete(repo.resolve("kind"));
        Files.createSymbolicLink(repo.resolve("kind"), Path.of("edited.txt"));
        Files.writeString(repo.resolve("staged.txt"), "staged\n");
        git(repo, "add", "staged.txt");
        Files.writeString(repo.resolve("untracked.txt"), "fresh\n");
        Files.write(repo.resolve("blob.bin"), new byte[] { 0, 1, 2, 0 });
        Files.setLastModifiedTime(repo.resolve("touched.txt"), FileTime.from(Instant.parse("2020-01-01T00:00:00Z")));
        byte[] index = Files.readAllBytes(repo.resolve(".git/index"));

        WorkspaceDiffView view = found(diff().diff("repo"));

        Map<String, WorkspaceFileChange> changes = byPath(view);
        assertEquals("repo", view.repository());
        assertFalse(view.truncated());
        assertEquals(Status.MODIFIED, changes.get("edited.txt").status());
        assertTrue(changes.get("edited.txt").diff().contains("@@ -1 +1,2 @@"), changes.get("edited.txt").diff());
        assertTrue(changes.get("edited.txt").diff().contains("+two"));
        assertEquals(Status.DELETED, changes.get("gone.txt").status());
        assertTrue(changes.get("gone.txt").diff().contains("-bye"));
        assertEquals(Status.RENAMED, changes.get("new name.txt").status());
        assertEquals("old.txt", changes.get("new name.txt").oldPath());
        assertEquals(Status.TYPE_CHANGED, changes.get("kind").status());
        assertTrue(changes.get("kind").diff().contains("new file mode 120000"), changes.get("kind").diff());
        assertEquals(Status.ADDED, changes.get("staged.txt").status());
        assertTrue(changes.get("staged.txt").diff().contains("+staged"));
        assertEquals(Status.UNTRACKED, changes.get("untracked.txt").status());
        assertTrue(changes.get("untracked.txt").diff().contains("+fresh"));
        assertTrue(changes.get("blob.bin").binary());
        assertFalse(changes.get("edited.txt").binary());
        assertFalse(changes.containsKey("touched.txt"), changes.keySet().toString());
        assertEquals(7, changes.size(), changes.keySet().toString());
        assertArrayEquals(index, Files.readAllBytes(repo.resolve(".git/index")));
    }

    @Test
    void aConflictedFileIsShownOnce() throws IOException {
        Path repo = repository(workspace.resolve("repo"), Map.of("a.txt", "base\n"));
        git(repo, "checkout", "-q", "-b", "other");
        Files.writeString(repo.resolve("a.txt"), "theirs\n");
        git(repo, "commit", "-q", "-a", "-m", "theirs");
        git(repo, "checkout", "-q", "-");
        Files.writeString(repo.resolve("a.txt"), "ours\n");
        git(repo, "commit", "-q", "-a", "-m", "ours");
        assertEquals(1, gitExit(repo, "merge", "other"));

        WorkspaceDiffView view = found(diff().diff("repo"));

        assertEquals(1, view.files().size(), view.toString());
        assertTrue(view.files().getFirst().diff().contains("+theirs"), view.toString());
    }

    @Test
    void aRepositoryWithoutACommitShowsWhatWasAdded() throws IOException {
        Path repo = Files.createDirectories(workspace.resolve("fresh"));
        git(repo, "init", "-q");
        Files.writeString(repo.resolve("first.txt"), "hello\n");
        git(repo, "add", "first.txt");

        WorkspaceDiffView view = found(diff().diff("fresh"));

        assertEquals(Status.ADDED, byPath(view).get("first.txt").status());
    }

    @Test
    void aLinkedWorktreeInsideTheWorkspaceIsRead() throws IOException {
        Path main = repository(workspace.resolve("main"), Map.of("a.txt", "a\n"));
        git(main, "worktree", "add", "-q", "-b", "side", workspace.resolve("side").toString());
        Files.writeString(workspace.resolve("side/a.txt"), "changed\n");

        WorkspaceDiffView view = found(diff().diff("side"));

        assertTrue(byPath(view).get("a.txt").diff().contains("+changed"));
        assertEquals(List.of("main", "side"), diff().repositories().repositories());
    }

    @Test
    void nothingTheRepositoryConfiguresIsRun() throws IOException {
        Path repo = repository(workspace.resolve("repo"), Map.of("a.txt", "a\n", "b.dat", "b\n"));
        Path marker = directory.resolve("ran");
        Path hostile = script(directory.resolve("hostile.sh"), marker);
        Path hooks = Files.createDirectories(directory.resolve("hooks"));
        script(hooks.resolve("post-index-change"), marker);
        Files.writeString(repo.resolve(".gitattributes"), "*.txt diff=evil filter=evil\n*.dat filter=long\n");
        Files.writeString(repo.resolve("a.txt"), "changed\n");
        Files.writeString(repo.resolve("b.dat"), "changed\n");
        Path included = directory.resolve("included");
        Files.writeString(included, "[diff]\n\texternal = " + hostile + "\n");
        for (String[] setting : new String[][] {
                { "diff.external", hostile.toString() }, { "diff.evil.command", hostile.toString() },
                { "diff.evil.textconv", hostile.toString() }, { "filter.evil.clean", hostile.toString() },
                { "filter.long.process", hostile.toString() }, { "core.fsmonitor", hostile.toString() },
                { "core.hooksPath", hooks.toString() }, { "core.pager", hostile.toString() },
                { "core.sshCommand", hostile.toString() }, { "include.path", included.toString() },
                { "core.worktree", directory.toString() } }) {
            git(repo, "config", "--file", ".git/config", setting[0], setting[1]);
        }
        Files.deleteIfExists(marker);

        WorkspaceDiffView view = found(diff().diff("repo"));

        assertFalse(Files.exists(marker), "a command configured by the repository ran");
        assertTrue(byPath(view).get("a.txt").diff().contains("+changed"), view.toString());
        assertTrue(byPath(view).get("b.dat").diff().contains("+changed"), view.toString());
    }

    @Test
    void theConfigurationOfANestedRepositoryIsNotRunEither() throws IOException {
        Path repo = repository(workspace.resolve("repo"), Map.of());
        Path nested = repository(repo.resolve("nested"), Map.of("a.txt", "a\n"));
        git(repo, "add", "nested");
        git(repo, "commit", "-q", "-m", "gitlink");
        Path marker = directory.resolve("ran");
        git(nested, "config", "core.fsmonitor", script(directory.resolve("hostile.sh"), marker).toString());
        Files.writeString(nested.resolve("a.txt"), "changed\n");

        found(diff().diff("repo"));

        assertFalse(Files.exists(marker), "a command configured by the nested repository ran");
    }

    @Test
    void aTokenIsRedactedInPatchesAndPaths() throws IOException {
        Path repo = repository(workspace.resolve("repo"), Map.of("a.txt", "a\n"));
        Files.writeString(repo.resolve("a.txt"), "token " + TOKEN + "\n");
        Files.writeString(repo.resolve(TOKEN + ".txt"), "secret " + RunAsShellFixture.CANARY_VALUE + "\n");

        String view = found(diff().diff("repo")).toString();

        assertFalse(view.contains(TOKEN), view);
        assertFalse(view.contains(RunAsShellFixture.CANARY_VALUE), view);
        assertTrue(view.contains(SecretRedactor.MASK), view);
    }

    @Test
    void aVeryLargeDiffIsCutAndSaysSo() throws IOException {
        Path repo = repository(workspace.resolve("repo"), Map.of());
        Files.writeString(repo.resolve("big.txt"), "line of text\n".repeat(100_000));
        Files.writeString(repo.resolve("small.txt"), "small\n");

        WorkspaceDiffView view = found(diff().diff("repo"));

        assertTrue(view.truncated());
        assertTrue(byPath(view).get("big.txt").truncated());
        assertTrue(byPath(view).get("big.txt").diff().length() <= WorkspaceDiff.Limits.DEFAULT.fileChars());
        assertFalse(byPath(view).get("small.txt").truncated());
    }

    @Test
    void theWholeAnswerHasABoundOfItsOwn() throws IOException {
        Path repo = repository(workspace.resolve("repo"), Map.of());
        for (int i = 0; i < 4; i++) {
            Files.writeString(repo.resolve("f" + i + ".txt"), "text\n".repeat(100));
        }

        WorkspaceDiffView view = found(diff(RunAsLauncher.disabled(),
                new WorkspaceDiff.Limits(Duration.ofSeconds(30), 1 << 20, 1000, 1500, 3, 3)).diff("repo"));

        assertTrue(view.truncated());
        assertEquals(3, view.files().size());
        assertTrue(view.files().stream().mapToInt(change -> change.diff().length()).sum() <= 1500, view.toString());
    }

    @Test
    void aTokenAcrossTheCutIsRedactedBeforeCutting() throws IOException {
        Path repo = repository(workspace.resolve("repo"), Map.of());
        Files.writeString(repo.resolve("a.txt"), "x".repeat(200) + " " + TOKEN + "\n");
        WorkspaceDiffView whole = found(diff().diff("repo"));
        int cut = whole.files().getFirst().diff().indexOf(SecretRedactor.MASK) + 5;
        Files.writeString(repo.resolve("a.txt"), "x".repeat(200) + " " + TOKEN + "\n");

        WorkspaceDiffView view = found(diff(RunAsLauncher.disabled(),
                new WorkspaceDiff.Limits(Duration.ofSeconds(30), 1 << 20, cut, 1 << 20, 10, 10)).diff("repo"));

        assertTrue(view.truncated());
        assertFalse(view.toString().contains("ghp_"), view.toString());
    }

    @Test
    void whatWasNotFullyReadDoesNotShowHalfALine() throws IOException {
        Path repo = repository(workspace.resolve("repo"), Map.of());
        Files.writeString(repo.resolve("a.txt"), ("y".repeat(40) + " " + TOKEN + "\n").repeat(50));

        WorkspaceDiffView view = found(diff(RunAsLauncher.disabled(),
                new WorkspaceDiff.Limits(Duration.ofSeconds(30), 600, 1 << 20, 1 << 20, 10, 10)).diff("repo"));

        assertTrue(view.truncated());
        assertFalse(view.toString().contains("ghp_"), view.toString());
    }

    @Test
    void pathsOutsideTheWorkspaceAreRefused() throws IOException {
        Path outside = repository(directory.resolve("outside"), Map.of("secret.txt", "outside\n"));
        Files.createSymbolicLink(workspace.resolve("link"), outside);
        Path pointer = Files.createDirectories(workspace.resolve("pointer"));
        Files.writeString(pointer.resolve(".git"), "gitdir: " + outside.resolve(".git") + "\n");
        Path linked = Files.createDirectories(workspace.resolve("linked"));
        Files.createSymbolicLink(linked.resolve(".git"), outside.resolve(".git"));
        Path common = repository(workspace.resolve("common"), Map.of());
        Files.writeString(common.resolve(".git/commondir"), outside.resolve(".git") + "\n");
        Path borrowing = repository(workspace.resolve("borrowing"), Map.of());
        Files.writeString(borrowing.resolve(".git/objects/info/alternates"), outside.resolve(".git/objects") + "\n");
        Path indexed = repository(workspace.resolve("indexed"), Map.of());
        Files.delete(indexed.resolve(".git/index"));
        Files.createSymbolicLink(indexed.resolve(".git/index"), outside.resolve(".git/index"));

        for (String name : List.of("../outside", outside.toString(), "link", "pointer", "linked", "common", "borrowing",
                "indexed")) {
            Outcome outcome = diff().diff(name);
            assertInstanceOf(Outcome.Refused.class, outcome, name + ": " + outcome);
        }
    }

    @Test
    void theRestrictionBeingOffDoesNotOpenTheRestOfTheDisk() throws IOException {
        repository(directory.resolve("outside"), Map.of());
        fixture.confinement.restrictToWorkspace = false;

        assertInstanceOf(Outcome.Refused.class, diff().diff("../outside"));
    }

    @Test
    void aLinkToAFileOutsideShowsItsTargetAndNotItsContent() throws IOException {
        Path secret = Files.writeString(directory.resolve("secret.txt"), "content from outside\n");
        Path repo = repository(workspace.resolve("repo"), Map.of("tracked", "a\n"));
        Files.createSymbolicLink(repo.resolve("untracked-link"), secret);
        Files.delete(repo.resolve("tracked"));
        Files.createSymbolicLink(repo.resolve("tracked"), secret);

        String view = found(diff().diff("repo")).toString();

        assertFalse(view.contains("content from outside"), view);
    }

    @Test
    void aDirectoryThatIsNotARepositoryIsNotFound() throws IOException {
        Files.createDirectories(workspace.resolve("plain"));

        assertInstanceOf(Outcome.Missing.class, diff().diff("plain"));
        assertInstanceOf(Outcome.Missing.class, diff().diff("nowhere"));
    }

    @Test
    void gitRunsThroughTheRunAsLauncher() throws IOException {
        Path repo = repository(workspace.resolve("repo"), Map.of("a.txt", "a\n"));
        Files.writeString(repo.resolve("a.txt"), "changed\n");
        Path log = directory.resolve("sudo.log");
        RunAsLauncher launcher = RunAsShellFixture.launcher(FakeSudo.working(directory, log), "/usr/bin:/bin");

        WorkspaceDiffView view = found(diff(launcher, WorkspaceDiff.Limits.DEFAULT).diff("repo"));

        assertTrue(byPath(view).get("a.txt").diff().contains("+changed"));
        List<String> invocations = FakeSudo.invocations(log);
        assertFalse(invocations.isEmpty());
        assertTrue(invocations.stream().allMatch(line -> line.startsWith("-n -u agentdev /usr/bin/env -i ")),
                invocations.toString());
        String removal = invocations.getLast();
        assertTrue(removal.contains(" rm -rf /"), removal);
        assertFalse(Files.exists(Path.of(removal.substring(removal.lastIndexOf(' ') + 1))), removal);
    }

    @Test
    void anUntrackedNestedRepositoryIsNamedWithoutItsContent() throws IOException {
        Path repo = repository(workspace.resolve("repo"), Map.of("a.txt", "a\n"));
        repository(repo.resolve("nested"), Map.of("b.txt", "content of the nested one\n"));

        WorkspaceDiffView view = found(diff().diff("repo"));

        assertEquals(Status.UNTRACKED, byPath(view).get("nested/").status());
        assertFalse(view.toString().contains("content of the nested one"), view.toString());
        assertFalse(view.truncated());
    }

    @Test
    void gitThatTakesTooLongIsStopped() throws IOException {
        repository(workspace.resolve("repo"), Map.of());
        RunAsLauncher launcher = RunAsShellFixture.launcher(
                FakeSudo.hanging(directory, directory.resolve("pid")), "/usr/bin:/bin");

        Outcome outcome = diff(launcher, new WorkspaceDiff.Limits(Duration.ofSeconds(1), 1000, 1000, 1000, 10, 10))
                .diff("repo");

        Outcome.Failed failed = assertInstanceOf(Outcome.Failed.class, outcome);
        assertTrue(failed.reason().contains("timed out"), failed.reason());
    }
}
