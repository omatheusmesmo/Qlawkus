package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;
import dev.omatheusmesmo.qlawkus.dto.JobOutput;

/**
 * A command started as a job outlives the call that started it: the call returns at once, and the exit code and
 * the output are read afterwards, which is what lets a build run past the limit of the shell tool.
 */
@DisabledOnOs(OS.WINDOWS)
class BackgroundJobTest {

    private static final String OWNER = "conversation-a";

    @TempDir
    Path root;

    private JobFixture fixture;
    private JobRegistry jobs;

    @BeforeEach
    void setUp() throws Exception {
        fixture = new JobFixture(root);
        jobs = fixture.registry();
    }

    private JobInfo awaitEnd(String id) {
        await().atMost(Duration.ofSeconds(15)).until(() -> !"running".equals(jobs.status(OWNER, id).state()));
        return jobs.status(OWNER, id);
    }

    @Test
    void aCommandThatRunsLongerThanTheCallReturnsAtOnceAndIsReadAfterwards() {
        long begin = System.nanoTime();
        JobInfo started = jobs.start(OWNER, "sleep 1; echo built; exit 3", null, "build");
        long tookMs = Duration.ofNanos(System.nanoTime() - begin).toMillis();

        assertTrue(tookMs < 900, "start must not wait for the command, took " + tookMs + "ms");
        assertEquals("running", started.state());
        assertEquals("build", started.label());
        assertNotNull(started.id());

        JobInfo ended = awaitEnd(started.id());
        assertEquals("exited", ended.state());
        assertEquals(3, ended.exitCode());
        JobOutput output = jobs.output(OWNER, started.id(), 0L, null);
        assertEquals("built\n", output.text());
        assertTrue(output.finished());
    }

    @Test
    void errorOutputIsKeptInTheSameStreamAsStandardOutput() {
        JobInfo started = jobs.start(OWNER, "echo out; echo err >&2", null, "mixed");

        awaitEnd(started.id());

        String text = jobs.output(OWNER, started.id(), 0L, null).text();
        assertTrue(text.contains("out\n") && text.contains("err\n"), text);
    }

    @Test
    void outputIsReadInSlicesThatContinueFromTheNextOffset() {
        JobInfo started = jobs.start(OWNER, "printf abcdef", null, "slices");
        awaitEnd(started.id());

        JobOutput first = jobs.output(OWNER, started.id(), 0L, 4);
        JobOutput second = jobs.output(OWNER, started.id(), first.nextOffset(), 4);

        assertEquals("abcd", first.text());
        assertEquals(4, first.nextOffset());
        assertEquals("ef", second.text());
        assertEquals(6, second.nextOffset());
        assertEquals(6, second.totalBytes());
    }

    @Test
    void withoutAnOffsetTheTailIsReturned() {
        JobInfo started = jobs.start(OWNER, "printf abcdef", null, "tail");
        awaitEnd(started.id());

        JobOutput tail = jobs.output(OWNER, started.id(), null, 3);

        assertEquals("def", tail.text());
        assertEquals(6, tail.nextOffset());
    }

    @Test
    void theJobRunsInTheRequestedWorkdirInsideTheWorkspace() throws Exception {
        Files.createDirectories(fixture.shell.workspace.resolve("sub"));
        JobInfo started = jobs.start(OWNER, "pwd", "sub", "where");
        awaitEnd(started.id());

        assertTrue(jobs.output(OWNER, started.id(), 0L, null).text().trim().endsWith("/sub"));
    }

    @Test
    void aJobGoesThroughTheRunAsLauncherLikeAnyShellCommand() throws Exception {
        Path log = root.resolve("sudo.log");
        RunAsLauncher launcher = RunAsShellFixture.launcher(FakeSudo.working(root, log), "/usr/bin:/bin");
        jobs = fixture.registry(launcher, JobFixture.LIMITS);

        JobInfo started = jobs.start(OWNER, "echo routed", null, "routed");
        awaitEnd(started.id());

        List<String> invocations = FakeSudo.invocations(log);
        assertEquals(1, invocations.size(), invocations.toString());
        assertTrue(invocations.get(0).startsWith("-n -u agentdev /usr/bin/env -i "), invocations.get(0));
        assertTrue(invocations.get(0).endsWith(" sh -c echo routed"), invocations.get(0));
    }
}
