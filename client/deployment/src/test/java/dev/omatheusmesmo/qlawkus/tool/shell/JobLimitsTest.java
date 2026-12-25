package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;
import dev.omatheusmesmo.qlawkus.dto.JobOutput;

/**
 * Jobs are bounded: how many run at once, how long one runs, how much of its output is kept, and how long a
 * finished one stays.
 */
@DisabledOnOs(OS.WINDOWS)
class JobLimitsTest {

    @TempDir
    Path root;

    private static JobLimits limits(int running, Duration runtime, long bytes, Duration retention) {
        return new JobLimits(running, runtime, bytes, retention);
    }

    @Test
    void moreJobsThanMaxRunningAreRefusedWithAClearMessage() throws Exception {
        JobRegistry jobs = new JobFixture(root).registry(limits(1, Duration.ofHours(1), 1 << 20, Duration.ofHours(1)));
        JobInfo first = jobs.start("conversation-a", "sleep 30", null, "first");

        JobInfo second = jobs.start("conversation-a", "sleep 30", null, "second");

        assertEquals("running", first.state());
        assertEquals("refused", second.state());
        assertTrue(second.message().contains("1") && second.message().contains("running"), second.message());
        jobs.stopAll("test");
    }

    @Test
    void aFinishedJobFreesItsSlot() throws Exception {
        JobRegistry jobs = new JobFixture(root).registry(limits(1, Duration.ofHours(1), 1 << 20, Duration.ofHours(1)));
        JobInfo first = jobs.start("conversation-a", "true", null, "first");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !"running".equals(jobs.status("conversation-a", first.id()).state()));

        assertEquals("running", jobs.start("conversation-a", "sleep 30", null, "second").state());
        jobs.stopAll("test");
    }

    @Test
    void outputPastTheCapKeepsTheTailAndSaysWhatWasDropped() throws Exception {
        JobFixture fixture = new JobFixture(root);
        JobRegistry jobs = fixture.registry(limits(4, Duration.ofHours(1), 400, Duration.ofHours(1)));
        JobInfo started = jobs.start("conversation-a", "i=1; while [ $i -le 200 ]; do echo line-$i; i=$((i+1)); done", null,
                "noisy");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !"running".equals(jobs.status("conversation-a", started.id()).state()));

        JobOutput output = jobs.output("conversation-a", started.id(), 0L, 100_000);

        assertTrue(output.text().contains("line-200"), output.text());
        assertTrue(output.text().startsWith("[earlier output dropped"), output.text());
        assertTrue(output.totalBytes() > 400);
        assertTrue(sizeOnDisk(fixture.directory) <= 400, "on disk: " + sizeOnDisk(fixture.directory));
    }

    @Test
    void aJobPastMaxRuntimeIsStoppedAndSaysItTimedOut() throws Exception {
        JobRegistry jobs = new JobFixture(root).registry(limits(4, Duration.ofMillis(400), 1 << 20, Duration.ofHours(1)));
        JobInfo started = jobs.start("conversation-a", "sleep 60", null, "forever");

        await().atMost(Duration.ofSeconds(10))
                .until(() -> !"running".equals(jobs.status("conversation-a", started.id()).state()));

        assertEquals("timed_out", jobs.status("conversation-a", started.id()).state());
    }

    @Test
    void aFinishedJobIsForgottenAfterTheRetentionAndItsOutputFileIsDeleted() throws Exception {
        JobFixture fixture = new JobFixture(root);
        JobRegistry jobs = fixture.registry(limits(4, Duration.ofHours(1), 1 << 20, Duration.ofMillis(200)));
        JobInfo started = jobs.start("conversation-a", "echo done", null, "short-lived");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !"running".equals(jobs.status("conversation-a", started.id()).state()));

        Thread.sleep(400);

        assertTrue(jobs.list("conversation-a").isEmpty());
        assertEquals("unknown", jobs.status("conversation-a", started.id()).state());
        assertEquals(0, filesOnDisk(fixture.directory));
    }

    private static long sizeOnDisk(Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(file -> file.getFileName().toString().endsWith(".log"))
                    .mapToLong(file -> file.toFile().length()).sum();
        }
    }

    private static long filesOnDisk(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            return 0;
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.count();
        }
    }
}
