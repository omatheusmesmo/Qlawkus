package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;

/**
 * Stopping the application stops every running job, so a rollout does not leave a build running in the
 * background, and the record says why they ended.
 */
@DisabledOnOs(OS.WINDOWS)
class JobShutdownTest {

    @TempDir
    Path root;

    @Test
    void stopAllEndsRunningJobsAndRecordsTheReason() throws Exception {
        JobFixture fixture = new JobFixture(root);
        JobRegistry jobs = fixture.registry();
        Path pidFile = fixture.shell.workspace.resolve("job.pid");
        JobInfo running = jobs.start("conversation-a", "echo $$ > job.pid; sleep 60", null, "long");
        JobInfo done = jobs.start("conversation-a", "true", null, "done");
        await().atMost(Duration.ofSeconds(10)).until(() -> Files.exists(pidFile) && !Files.readString(pidFile).isBlank());
        await().atMost(Duration.ofSeconds(10)).until(() -> !"running".equals(jobs.status("conversation-a", done.id()).state()));
        long pid = Long.parseLong(Files.readString(pidFile).trim());

        jobs.stopAll("shutdown");

        JobInfo after = jobs.status("conversation-a", running.id());
        assertEquals("killed", after.state());
        assertTrue(after.message().contains("shutdown"), after.message());
        assertEquals("exited", jobs.status("conversation-a", done.id()).state());
        await().atMost(Duration.ofSeconds(10))
                .until(() -> ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false) == false);
    }
}
