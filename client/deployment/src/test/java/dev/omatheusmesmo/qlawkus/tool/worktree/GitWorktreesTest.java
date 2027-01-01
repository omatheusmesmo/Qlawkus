package dev.omatheusmesmo.qlawkus.tool.worktree;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.tool.shell.ChildEnvironment;
import dev.omatheusmesmo.qlawkus.tool.shell.ConfinementFixture;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

@DisabledOnOs(OS.WINDOWS)
class GitWorktreesTest {

    @TempDir
    Path base;

    private Path workspace;
    private Path home;
    private Path repository;
    private GitWorktrees worktrees;

    @BeforeEach
    void setUp() throws Exception {
        workspace = Files.createDirectories(base.resolve("workspace")).toRealPath();
        home = Files.createDirectories(base.resolve("home"));
        repository = repository(workspace.resolve("project"));
        worktrees = newWorktrees();
    }

    private GitWorktrees newWorktrees() {
        ChildEnvironment environment = mock(ChildEnvironment.class);
        when(environment.build()).thenReturn(Map.of("PATH", System.getenv("PATH"), "HOME", home.toString(),
                "GIT_CONFIG_NOSYSTEM", "1", "GIT_CONFIG_GLOBAL", "/dev/null"));
        when(environment.configuredSecrets()).thenReturn(Map.of());
        return new GitWorktrees(ConfinementFixture.over(workspace), RunAsLauncher.disabled(), environment,
                new SecretRedactor(environment), base.resolve("state/worktrees.json"));
    }

    private Path repository(Path directory) throws Exception {
        Files.createDirectories(directory);
        git(directory, "init", "-q", "-b", "main");
        Files.writeString(directory.resolve("README.md"), "example\n");
        git(directory, "add", "README.md");
        git(directory, "commit", "-q", "-m", "first");
        return directory;
    }

    private String git(Path directory, String... arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("git", "-c", "user.name=Example", "-c",
                "user.email=example@example.org", "-C", directory.toString()));
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().put("HOME", home.toString());
        builder.environment().put("GIT_CONFIG_NOSYSTEM", "1");
        builder.environment().put("GIT_CONFIG_GLOBAL", "/dev/null");
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), output);
        return output.strip();
    }

    private void commit(Path directory, String file) throws Exception {
        Files.writeString(directory.resolve(file), file);
        git(directory, "add", file);
        git(directory, "commit", "-q", "-m", file);
    }

    @Test
    void aWorktreeIsMadeUnderTheWorkspaceOnANewBranchAndItsOriginIsKept() throws Exception {
        String head = git(repository, "rev-parse", "HEAD");

        Worktree made = worktrees.create("project", "feat/one");

        Path path = Path.of(made.path());
        assertTrue(path.startsWith(workspace.resolve(".worktrees")), made.path());
        assertEquals("feat/one", git(path, "branch", "--show-current"));
        assertEquals("example\n", Files.readString(path.resolve("README.md")));
        assertEquals(repository.toString(), made.repository());
        assertEquals(head, made.base());
        assertEquals("main", made.baseBranch());
        assertEquals(List.of(made), newWorktrees().list());
        assertEquals("", git(repository, "status", "--porcelain"));
    }

    @Test
    void parallelTasksDoNotTouchEachOther() throws Exception {
        CompletableFuture<Worktree> first = CompletableFuture.supplyAsync(() -> worktrees.create("project", "one"));
        CompletableFuture<Worktree> second = CompletableFuture.supplyAsync(() -> worktrees.create("project", "two"));

        Path one = Path.of(first.get().path());
        Path two = Path.of(second.get().path());
        Files.writeString(one.resolve("README.md"), "from one\n");
        Files.writeString(two.resolve("README.md"), "from two\n");

        assertEquals("from one\n", Files.readString(one.resolve("README.md")));
        assertEquals("from two\n", Files.readString(two.resolve("README.md")));
        assertEquals("example\n", Files.readString(repository.resolve("README.md")));
        assertEquals(2, worktrees.list().size());
    }

    @Test
    void aRepositoryOutsideTheWorkspaceIsRefused() throws Exception {
        Path outside = repository(base.resolve("outside"));
        Files.createSymbolicLink(workspace.resolve("linked"), outside);
        Files.createDirectories(workspace.resolve("pointer"));
        Files.writeString(workspace.resolve("pointer/.git"), "gitdir: " + outside.resolve(".git") + "\n");

        for (String name : List.of("../outside", outside.toString(), "linked", "pointer")) {
            assertThrows(WorktreeException.class, () -> worktrees.create(name, "x"), name);
        }

        assertEquals("", git(outside, "worktree", "list", "--porcelain").replaceFirst("(?s)^worktree .*?branch \\S+", ""));
        assertEquals(List.of(), worktrees.list());
    }

    @Test
    void aWorktreeFolderThatLinksOutOfTheWorkspaceIsRefused() throws Exception {
        Path outside = Files.createDirectories(base.resolve("elsewhere"));
        Files.createSymbolicLink(workspace.resolve(".worktrees"), outside);

        assertThrows(WorktreeException.class, () -> worktrees.create("project", "x"));

        try (var files = Files.list(outside)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void aFolderThatIsNotARepositoryIsRefusedEvenWhenOneEnclosesTheWorkspace() throws Exception {
        repository(base);
        Files.createDirectories(workspace.resolve("plain"));

        assertThrows(WorktreeException.class, () -> worktrees.create("plain", "x"));
    }

    @Test
    void aBranchNameThatCouldBeReadAsSomethingElseIsRefused() {
        for (String name : List.of("", "  ", "-x", "--detach", "HEAD", "a b", "a..b", "a/", "a.lock", "a~1", "@{-1}",
                "x;touch y", "a//b")) {
            assertThrows(WorktreeException.class, () -> worktrees.create("project", name), name);
        }
        assertThrows(WorktreeException.class, () -> worktrees.create("project", null));
        assertThrows(WorktreeException.class, () -> worktrees.create("project", "main"));
        assertEquals(List.of(), worktrees.list());
    }

    @Test
    void creationRunsNoHookNoFilterAndNoMonitorOfTheRepository() throws Exception {
        Path marker = base.resolve("ran");
        Path script = base.resolve("script.sh");
        Files.writeString(script, "#!/bin/sh\necho ran >> " + marker + "\ncat\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        Files.writeString(repository.resolve(".gitattributes"), "* filter=evil\n");
        git(repository, "add", ".gitattributes");
        git(repository, "commit", "-q", "-m", "attributes");
        Files.copy(script, repository.resolve(".git/hooks/post-checkout"));
        Files.setPosixFilePermissions(repository.resolve(".git/hooks/post-checkout"),
                PosixFilePermissions.fromString("rwx------"));
        git(repository, "config", "filter.evil.smudge", script.toString());
        git(repository, "config", "filter.evil.clean", script.toString());
        git(repository, "config", "filter.evil.required", "true");
        git(repository, "config", "core.fsmonitor", script.toString());
        Files.deleteIfExists(marker);

        Worktree made = worktrees.create("project", "x");
        worktrees.remove(made.path());

        assertFalse(Files.exists(marker));
    }

    @Test
    void aCleanWorktreeIsRemoved() {
        Worktree made = worktrees.create("project", "x");

        worktrees.remove(made.path());

        assertFalse(Files.exists(Path.of(made.path())));
        assertEquals(List.of(), worktrees.list());
    }

    @Test
    void aWorktreeWithAChangeIsNotRemoved() throws Exception {
        Worktree modified = worktrees.create("project", "modified");
        Files.writeString(Path.of(modified.path(), "README.md"), "changed\n");
        Worktree untracked = worktrees.create("project", "untracked");
        Files.writeString(Path.of(untracked.path(), "new.txt"), "new\n");
        git(repository, "config", "status.showUntrackedFiles", "no");
        Worktree staged = worktrees.create("project", "staged");
        Files.writeString(Path.of(staged.path(), "new.txt"), "new\n");
        git(Path.of(staged.path()), "add", "new.txt");

        for (Worktree worktree : List.of(modified, untracked, staged)) {
            WorktreeException refused = assertThrows(WorktreeException.class, () -> worktrees.remove(worktree.path()),
                    worktree.branch());
            assertEquals("Not removed: it holds changes that are not committed.", refused.getMessage());
            assertTrue(Files.exists(Path.of(worktree.path())), worktree.branch());
        }
        assertEquals(3, worktrees.list().size());
    }

    @Test
    void commitsThatNoOtherBranchHasCountAsWork() throws Exception {
        Worktree made = worktrees.create("project", "x");
        commit(Path.of(made.path()), "work.txt");

        assertThrows(WorktreeException.class, () -> worktrees.remove(made.path()));

        git(repository, "branch", "kept", "x");
        worktrees.remove(made.path());
        assertFalse(Files.exists(Path.of(made.path())));
        assertEquals("work.txt", git(repository, "log", "-1", "--format=%s", "x"));
    }

    @Test
    void aPushedCommitIsNotWorkThatWouldBeLost() throws Exception {
        Path remote = base.resolve("remote.git");
        git(base, "init", "-q", "--bare", remote.toString());
        git(repository, "remote", "add", "origin", remote.toString());
        Worktree made = worktrees.create("project", "x");
        commit(Path.of(made.path()), "work.txt");
        git(Path.of(made.path()), "push", "-q", "origin", "x");

        worktrees.remove(made.path());

        assertFalse(Files.exists(Path.of(made.path())));
    }

    @Test
    void aCommitOnADetachedHeadIsWork() throws Exception {
        Worktree made = worktrees.create("project", "x");
        git(Path.of(made.path()), "checkout", "-q", "--detach");
        commit(Path.of(made.path()), "work.txt");

        assertThrows(WorktreeException.class, () -> worktrees.remove(made.path()));
        assertTrue(Files.exists(Path.of(made.path(), "work.txt")));
    }

    @Test
    void onlyAWorktreeItMadeIsRemoved() throws Exception {
        Path other = workspace.resolve("by-hand");
        git(repository, "worktree", "add", "-q", "-b", "by-hand", other.toString());

        assertThrows(WorktreeException.class, () -> worktrees.remove("by-hand"));
        assertThrows(WorktreeException.class, () -> worktrees.remove("project"));
        assertThrows(WorktreeException.class, () -> worktrees.remove("../outside"));
        assertTrue(Files.exists(other));
    }

    @Test
    void aReleasedTaskLeavesNothingWhenItChangedNothing() throws Exception {
        Worktree made = worktrees.hold("crew a/one", "project", "crew/a-one");
        assertEquals(List.of("crew a/one"), worktrees.activeHolders());
        assertThrows(WorktreeException.class, () -> worktrees.remove(made.path()));

        assertTrue(worktrees.release("crew a/one").isEmpty());

        assertFalse(Files.exists(Path.of(made.path())));
        assertEquals("", git(repository, "branch", "--list", "crew/a-one"));
        assertEquals(List.of(), worktrees.list());
    }

    @Test
    void aReleasedTaskKeepsChangesAndCommitsAndGetsTheSameWorktreeBack() throws Exception {
        Worktree dirty = worktrees.hold("crew a/dirty", "project", "crew/a-dirty");
        Files.writeString(Path.of(dirty.path(), "new.txt"), "new\n");
        Worktree committed = worktrees.hold("crew a/committed", "project", "crew/a-committed");
        commit(Path.of(committed.path()), "work.txt");
        git(repository, "branch", "copy", "crew/a-committed");

        assertEquals(dirty.path(), worktrees.release("crew a/dirty").orElseThrow().path());
        assertEquals(committed.path(), worktrees.release("crew a/committed").orElseThrow().path());

        assertEquals(List.of(), worktrees.activeHolders());
        assertTrue(Files.exists(Path.of(dirty.path(), "new.txt")));
        assertEquals(dirty.path(), worktrees.hold("crew a/dirty", "project", "crew/a-dirty").path());
        assertTrue(worktrees.release("nobody").isEmpty());
    }

    @Test
    void aRetryOfATaskWhoseBranchWasLeftBehindGetsAFreshBranch() throws Exception {
        git(repository, "branch", "crew/a-one");

        Worktree made = worktrees.hold("crew a/one", "project", "crew/a-one");

        assertTrue(made.branch().startsWith("crew/a-one-"), made.branch());
    }

    @Test
    void aWorktreeWhoseFolderIsGoneIsForgotten() throws Exception {
        Worktree made = worktrees.hold("crew a/one", "project", "crew/a-one");
        try (var files = Files.walk(Path.of(made.path()))) {
            files.sorted(Comparator.reverseOrder()).forEach(file -> file.toFile().delete());
        }

        assertTrue(worktrees.release("crew a/one").isEmpty());
        assertEquals(List.of(), worktrees.list());
    }
}
