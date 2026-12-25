package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;

/**
 * A job does not survive a restart as a process, but its record and output do: what ended is still readable, and
 * what was running is reported as stopped by the restart, never as running and never as missing.
 */
@DisabledOnOs(OS.WINDOWS)
class JobPersistenceTest {

    @TempDir
    Path root;

    @Test
    void aFinishedJobIsStillReadableAfterARestartByTheConversationThatStartedIt() throws Exception {
        JobFixture fixture = new JobFixture(root);
        JobRegistry before = fixture.registry();
        JobInfo started = before.start("conversation-a", "echo kept; exit 3", null, "build");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !"running".equals(before.status("conversation-a", started.id()).state()));

        JobRegistry after = fixture.registry();

        JobInfo status = after.status("conversation-a", started.id());
        assertEquals("exited", status.state());
        assertEquals(3, status.exitCode());
        assertEquals("build", status.label());
        assertTrue(after.output("conversation-a", started.id(), 0L, null).text().contains("kept"));
        assertEquals("unknown", after.status("conversation-b", started.id()).state());
        assertEquals("unknown", after.status(null, started.id()).state());
    }

    @Test
    void aJobRunningWhenTheApplicationWasKilledIsReportedAsStoppedByTheRestart() throws Exception {
        JobFixture fixture = new JobFixture(root);
        JobRegistry before = fixture.registry();
        JobInfo started = before.start("conversation-a", "echo partial; sleep 60", null, "long");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> before.output("conversation-a", started.id(), 0L, null).text().contains("partial"));

        JobRegistry after = fixture.registry();

        JobInfo status = after.status("conversation-a", started.id());
        assertEquals("killed", status.state());
        assertTrue(status.message().contains("restart"), status.message());
        assertTrue(after.output("conversation-a", started.id(), 0L, null).text().contains("partial"));
        before.stopAll("test");
    }

    @Test
    void aShutdownLeavesTheReasonForTheNextStart() throws Exception {
        JobFixture fixture = new JobFixture(root);
        JobRegistry before = fixture.registry();
        JobInfo started = before.start("conversation-a", "sleep 60", null, "long");

        before.stopAll("shutdown");
        JobRegistry after = fixture.registry();

        JobInfo status = after.status("conversation-a", started.id());
        assertEquals("killed", status.state());
        assertEquals("Stopped: shutdown.", status.message());
    }

    @Test
    void aRecordThatCannotBeReadIsDroppedWithItsOutput() throws Exception {
        JobFixture fixture = new JobFixture(root);
        Files.createDirectories(fixture.directory);
        Path record = Files.writeString(fixture.directory.resolve("broken.json"), "{not json");
        Path output = Files.writeString(fixture.directory.resolve("broken.log"), "text");
        Path orphan = Files.writeString(fixture.directory.resolve("orphan.log"), "text");

        JobRegistry jobs = fixture.registry();

        assertTrue(jobs.listAll().isEmpty());
        assertFalse(Files.exists(record));
        assertFalse(Files.exists(output));
        assertFalse(Files.exists(orphan));
    }

    @Test
    void aRecordWrittenBeforeTheOutputWasCappedIsReadAsNothingDropped() throws Exception {
        JobFixture fixture = new JobFixture(root);
        Files.createDirectories(fixture.directory);
        String ended = Instant.now().toString();
        Files.writeString(fixture.directory.resolve("legacy1.json"), "{\"id\":\"legacy1\","
                + "\"owner\":\"conversation-a\",\"startedAt\":\"" + ended + "\",\"endedAt\":\"" + ended + "\","
                + "\"state\":\"exited\",\"exitCode\":0}");
        Files.writeString(fixture.directory.resolve("legacy1.log"), "kept");

        JobRegistry jobs = fixture.registry();

        assertEquals("exited", jobs.status("conversation-a", "legacy1").state());
        assertEquals("kept", jobs.output("conversation-a", "legacy1", 0L, null).text());
    }

    @Test
    void retentionRemovesTheRecordAndTheOutputOfARestoredJob() throws Exception {
        JobFixture fixture = new JobFixture(root);
        JobRegistry before = fixture.registry();
        JobInfo started = before.start("conversation-a", "echo done", null, "quick");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !"running".equals(before.status("conversation-a", started.id()).state()));

        JobRegistry after = fixture.registry(new JobLimits(4, Duration.ofHours(2), 16L << 20, Duration.ZERO));

        assertTrue(after.listAll().isEmpty());
        try (Stream<Path> files = Files.list(fixture.directory)) {
            assertEquals(0, files.count());
        }
    }
}
