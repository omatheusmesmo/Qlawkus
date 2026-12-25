package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;

/**
 * Stopping a job ends the command and every process it started, not just the shell that launched it.
 */
@DisabledOnOs(OS.WINDOWS)
class JobStopTest {

    @TempDir
    Path root;

    @Test
    void stopEndsTheCommandAndTheChildItSpawned() throws Exception {
        JobFixture fixture = new JobFixture(root);
        JobRegistry jobs = fixture.registry();
        Path pidFile = fixture.shell.workspace.resolve("child.pid");
        JobInfo started = jobs.start("conversation-a",
                "sleep 60 & echo $! > child.pid; wait", null, "with-child");
        await().atMost(Duration.ofSeconds(10)).until(() -> Files.exists(pidFile) && !Files.readString(pidFile).isBlank());
        long childPid = Long.parseLong(Files.readString(pidFile).trim());
        Optional<ProcessHandle> child = ProcessHandle.of(childPid);
        assertTrue(child.isPresent() && child.get().isAlive());

        JobInfo stopped = jobs.stop("conversation-a", started.id());

        assertEquals("killed", stopped.state());
        await().atMost(Duration.ofSeconds(10))
                .until(() -> ProcessHandle.of(childPid).map(ProcessHandle::isAlive).orElse(false) == false);
        assertEquals("killed", jobs.status("conversation-a", started.id()).state());
    }

    @Test
    void stoppingAJobThatAlreadyEndedKeepsItsOutcome() throws Exception {
        JobRegistry jobs = new JobFixture(root).registry();
        JobInfo started = jobs.start("conversation-a", "exit 0", null, "quick");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !"running".equals(jobs.status("conversation-a", started.id()).state()));

        JobInfo stopped = jobs.stop("conversation-a", started.id());

        assertEquals("exited", stopped.state());
        assertFalse(stopped.message() == null);
    }
}
