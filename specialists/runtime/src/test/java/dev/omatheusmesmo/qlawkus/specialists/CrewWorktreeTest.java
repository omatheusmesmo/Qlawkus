package dev.omatheusmesmo.qlawkus.specialists;

import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.await;
import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.queueing;
import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.settings;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyGate;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.tool.shell.ChildEnvironment;
import dev.omatheusmesmo.qlawkus.tool.shell.ConfinementFixture;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.tool.worktree.GitWorktrees;

@DisabledOnOs(OS.WINDOWS)
class CrewWorktreeTest {

    private static final CrewOrigin ORIGIN = new CrewOrigin("telegram:42", "telegram", "42");
    private static final Pattern TOLD = Pattern.compile("Your own git worktree is (\\S+), on the new branch");

    @TempDir
    Path base;

    private Path workspace;
    private Path home;
    private Path repository;
    private GitWorktrees worktrees;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final List<MessageCardReadyEvent> notices = new CopyOnWriteArrayList<>();
    private final CountDownLatch gate = new CountDownLatch(1);
    private final Map<String, String> told = new ConcurrentHashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        workspace = Files.createDirectories(base.resolve("workspace")).toRealPath();
        home = Files.createDirectories(base.resolve("home"));
        repository = Files.createDirectories(workspace.resolve("project"));
        git(repository, "init", "-q", "-b", "main");
        Files.writeString(repository.resolve("README.md"), "example\n");
        git(repository, "add", "README.md");
        git(repository, "commit", "-q", "-m", "first");
        ChildEnvironment environment = mock(ChildEnvironment.class);
        when(environment.build()).thenReturn(Map.of("PATH", System.getenv("PATH"), "HOME", home.toString(),
                "GIT_CONFIG_NOSYSTEM", "1", "GIT_CONFIG_GLOBAL", "/dev/null"));
        when(environment.configuredSecrets()).thenReturn(Map.of());
        worktrees = new GitWorktrees(ConfinementFixture.over(workspace), RunAsLauncher.disabled(), environment,
                new SecretRedactor(environment), base.resolve("state/worktrees.json"));
    }

    @AfterEach
    void release() throws InterruptedException {
        gate.countDown();
        executor.shutdownNow();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS), "a worker outlived its test");
    }

    private void git(Path directory, String... arguments) throws IOException, InterruptedException {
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
    }

    private CrewService service(SpecialistsConfig.CrewSettings settings, CrewWorkerTurn turn) {
        return new CrewService(settings, new CrewStore(base.resolve("state/crews")), workspace, turn,
                prompt -> "", executor, notices::add, event -> {
                }, event -> {
                }, event -> {
                }, event -> {
                }, text -> text, Clock.systemUTC(), 0, new ScheduledThreadPoolExecutor(1), AgentMeters.disabled(),
                List.of(SpecialistsConfig.Tier.DEFAULT), CrewTracing.disabled(), null,
                ActivityLog.NOOP, AutonomyGate.OPEN, worktrees);
    }

    private static CrewTask task(String name) {
        return new CrewTask(name, "work", "execute", null, null, null, false, null, "project");
    }

    private Path directory(String prompt) {
        Matcher matcher = TOLD.matcher(prompt);
        assertTrue(matcher.find(), prompt);
        return Path.of(matcher.group(1));
    }

    private static void write(Path directory, String file) {
        try {
            Files.writeString(directory.resolve(file), file);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private CrewWorktree of(CrewService crews, String id, String worker) {
        return crews.status(id).workers().stream().filter(entry -> entry.name().equals(worker)).findFirst()
                .orElseThrow().worktree();
    }

    private void finished(CrewService crews, String id) {
        await(() -> crews.status(id).workers().stream().allMatch(worker -> worker.state().isFinished())
                && !crews.isActive(id));
    }

    private CrewWorkerTurn writing(Function<String, String> file) {
        return (conversation, prompt, origin) -> {
            Path directory = directory(prompt);
            told.put(conversation.substring(conversation.lastIndexOf('-') + 1), directory.toString());
            String name = file.apply(conversation);
            if (name != null) {
                write(directory, name);
            }
            return "done";
        };
    }

    @Test
    void twoTasksWorkInTheirOwnTreeAndOnlyTheOneWithChangesIsKeptAndNamed() {
        CrewService crews = service(settings(true, 4, 2, Duration.ofMinutes(1), 4000, 20),
                writing(conversation -> conversation.endsWith("writer") ? "change.txt" : null));

        Crew crew = crews.start("code", List.of(task("writer"), task("reader")), ORIGIN);
        finished(crews, crew.id());

        assertNotEquals(told.get("writer"), told.get("reader"));
        CrewWorktree kept = of(crews, crew.id(), "writer");
        assertEquals(told.get("writer"), kept.path());
        assertTrue(Files.exists(Path.of(kept.path(), "change.txt")));
        assertTrue(kept.branch().startsWith("crew/" + crew.id() + "-writer"), kept.branch());
        assertFalse(of(crews, crew.id(), "reader").exists());
        assertFalse(Files.exists(Path.of(told.get("reader"))));
        assertFalse(Files.exists(repository.resolve("change.txt")));
        await(() -> !notices.isEmpty());
        assertTrue(CrewFixtures.text(notices.getFirst()).contains(kept.path()), CrewFixtures.text(notices.getFirst()));
        assertTrue(CrewResultFrame.prompt(crews.status(crew.id()), false).contains(kept.branch()));
        assertEquals(List.of(), worktrees.activeHolders());
    }

    @Test
    void aFailedWorkerKeepsWhatItChanged() {
        CrewService crews = service(settings(true, 4, 1, Duration.ofMinutes(1), 4000, 20), (conversation, prompt, origin) -> {
            write(directory(prompt), "half.txt");
            throw new IllegalStateException("boom");
        });

        Crew crew = crews.start("code", List.of(task("one")), ORIGIN);
        finished(crews, crew.id());

        assertEquals(WorkerState.FAILED, crews.status(crew.id()).workers().getFirst().state());
        assertTrue(Files.exists(Path.of(of(crews, crew.id(), "one").path(), "half.txt")));
    }

    @Test
    void aFailedWorkerThatChangedNothingLeavesNothing() {
        CrewService crews = service(settings(true, 4, 1, Duration.ofMinutes(1), 4000, 20), (conversation, prompt, origin) -> {
            told.put("one", directory(prompt).toString());
            throw new IllegalStateException("boom");
        });

        Crew crew = crews.start("code", List.of(task("one")), ORIGIN);
        finished(crews, crew.id());

        assertFalse(of(crews, crew.id(), "one").exists());
        assertFalse(Files.exists(Path.of(told.get("one"))));
        assertEquals(List.of(), worktrees.list());
    }

    @Test
    void aTimedOutWorkerKeepsWhatItChanged() {
        CrewService crews = service(settings(true, 4, 1, Duration.ofMillis(1500), 4000, 20), (conversation, prompt, origin) -> {
            write(directory(prompt), "half.txt");
            block();
            return "late";
        });

        Crew crew = crews.start("code", List.of(task("one")), ORIGIN);
        finished(crews, crew.id());

        assertEquals(WorkerState.TIMEOUT, crews.status(crew.id()).workers().getFirst().state());
        await(() -> worktrees.activeHolders().isEmpty());
        assertTrue(Files.exists(Path.of(of(crews, crew.id(), "one").path(), "half.txt")));
    }

    @Test
    void aCancelledWorkerThatChangedNothingLeavesNothingOnceItStops() {
        CountDownLatch started = new CountDownLatch(1);
        CrewService crews = service(settings(true, 4, 1, Duration.ofMinutes(1), 4000, 20), (conversation, prompt, origin) -> {
            told.put("one", directory(prompt).toString());
            started.countDown();
            block();
            return "late";
        });
        Crew crew = crews.start("code", List.of(task("one")), ORIGIN);
        awaitLatch(started);

        crews.cancel(crew.id());

        await(() -> worktrees.list().isEmpty());
        assertFalse(Files.exists(Path.of(told.get("one"))));
        await(() -> !of(crews, crew.id(), "one").exists());
    }

    @Test
    void aCancelledWorkerKeepsWhatItChanged() {
        CountDownLatch started = new CountDownLatch(1);
        CrewService crews = service(settings(true, 4, 1, Duration.ofMinutes(1), 4000, 20), (conversation, prompt, origin) -> {
            write(directory(prompt), "half.txt");
            started.countDown();
            block();
            return "late";
        });
        Crew crew = crews.start("code", List.of(task("one")), ORIGIN);
        awaitLatch(started);

        crews.cancel(crew.id());

        await(() -> worktrees.activeHolders().isEmpty());
        assertTrue(Files.exists(Path.of(of(crews, crew.id(), "one").path(), "half.txt")));
    }

    @Test
    void aRestartKeepsOrCleansByTheSameRuleWhatRunningWorkersLeft() {
        CountDownLatch started = new CountDownLatch(2);
        CrewWorkerTurn turn = (conversation, prompt, origin) -> {
            Path directory = directory(prompt);
            String name = conversation.substring(conversation.lastIndexOf('-') + 1);
            told.put(name, directory.toString());
            if (name.equals("writer")) {
                write(directory, "half.txt");
            }
            started.countDown();
            block();
            return "late";
        };
        var settings = queueing(4, 2, 1, 0, true);
        CrewService first = service(settings, turn);
        Crew crew = first.start("code", List.of(task("writer"), task("reader")), ORIGIN);
        awaitLatch(started);
        first.stop();

        CrewService second = service(settings, turn);
        second.recover();

        assertEquals(WorkerState.INTERRUPTED, second.status(crew.id()).workers().getFirst().state());
        CrewWorktree kept = of(second, crew.id(), "writer");
        assertTrue(Files.exists(Path.of(kept.path(), "half.txt")));
        assertFalse(of(second, crew.id(), "reader").exists());
        assertFalse(Files.exists(Path.of(told.get("reader"))));
        assertEquals(1, worktrees.list().size());
    }

    @Test
    void aRetryGoesOnInTheWorktreeTheFailedRunLeft() {
        CrewService crews = service(settings(true, 4, 1, Duration.ofMinutes(1), 4000, 20), (conversation, prompt, origin) -> {
            Path directory = directory(prompt);
            if (!Files.exists(directory.resolve("half.txt"))) {
                write(directory, "half.txt");
                throw new IllegalStateException("boom");
            }
            told.put("retry", directory.toString());
            return "done";
        });
        Crew crew = crews.start("code", List.of(task("one")), ORIGIN);
        finished(crews, crew.id());
        String first = of(crews, crew.id(), "one").path();

        crews.retryWorker(crew.id(), "one", null);
        finished(crews, crew.id());

        assertEquals(first, told.get("retry"));
        assertEquals(first, of(crews, crew.id(), "one").path());
    }

    @Test
    void retryingAnInterruptedWorkerWithANoteReusesItsWorktree() {
        CountDownLatch started = new CountDownLatch(1);
        var settings = queueing(4, 1, 1, 0, true);
        CrewService first = service(settings, (conversation, prompt, origin) -> {
            Path directory = directory(prompt);
            write(directory, "half.txt");
            started.countDown();
            block();
            return "late";
        });
        Crew crew = first.start("code", List.of(task("one")), ORIGIN);
        awaitLatch(started);
        first.stop();

        CrewService second = service(settings, (conversation, prompt, origin) -> {
            Path directory = directory(prompt);
            told.put("retry-path", directory.toString());
            told.put("retry-had-file", Boolean.toString(Files.exists(directory.resolve("half.txt"))));
            told.put("retry-had-note", Boolean.toString(prompt.contains("finish it")));
            return "done";
        });
        second.recover();
        String kept = of(second, crew.id(), "one").path();
        assertEquals(WorkerState.INTERRUPTED, second.status(crew.id()).workers().getFirst().state());

        second.retryWorker(crew.id(), "one", "finish it");
        finished(second, crew.id());

        assertEquals(kept, told.get("retry-path"));
        assertEquals("true", told.get("retry-had-file"));
        assertEquals("true", told.get("retry-had-note"));
    }

    @Test
    void aRepositoryOutsideTheWorkspaceRefusesTheCrew() {
        CrewService crews = service(settings(true, 4, 1, Duration.ofMinutes(1), 4000, 20), (c, p, o) -> "done");
        CrewTask outside = new CrewTask("one", "work", null, null, null, null, false, null, "../outside");

        assertThrows(SpecialistProblem.class, () -> crews.start("code", List.of(outside), ORIGIN));
        assertEquals(List.of(), crews.list());
    }

    @Test
    void aTaskOfAFolderThatIsNoRepositoryFailsAndSaysWhy() throws IOException {
        Files.createDirectories(workspace.resolve("plain"));
        CrewService crews = service(settings(true, 4, 1, Duration.ofMinutes(1), 4000, 20), (c, p, o) -> "done");

        Crew crew = crews.start("code",
                List.of(new CrewTask("one", "work", null, null, null, null, false, null, "plain")), ORIGIN);
        finished(crews, crew.id());

        CrewWorker worker = crews.status(crew.id()).workers().getFirst();
        assertEquals(WorkerState.FAILED, worker.state());
        assertTrue(worker.error().startsWith("no worktree: "), worker.error());
    }

    private void block() {
        try {
            gate.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertTrue(latch.await(30, TimeUnit.SECONDS));
        } catch (InterruptedException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
