package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * What the owner reads on the dashboard about background jobs: how many started, how each ended and how long
 * they ran, with the state as the only tag, so no command, label or id ever reaches a meter.
 */
@DisabledOnOs(OS.WINDOWS)
class JobMetersTest {

    @TempDir
    Path root;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @Test
    void startsAndEndsAreCountedByStateAndTimed() throws Exception {
        JobFixture fixture = new JobFixture(root);
        JobRegistry jobs = fixture.registry(RunAsLauncher.disabled(), JobFixture.LIMITS, new AgentMeters(meters));
        JobInfo ok = jobs.start("conversation-a", "true", null, "ok secret-label");
        JobInfo stopped = jobs.start("conversation-a", "sleep 30", null, "stopped");
        jobs.stop("conversation-a", stopped.id());
        await().atMost(Duration.ofSeconds(10)).until(() -> !"running".equals(jobs.status("conversation-a", ok.id()).state()));

        assertEquals(2.0, meters.counter(AgentMeters.SHELL_JOB_STARTED).count());
        assertEquals(1.0, meters.counter(AgentMeters.SHELL_JOB_FINISHED, "state", "exited").count());
        assertEquals(1.0, meters.counter(AgentMeters.SHELL_JOB_FINISHED, "state", "killed").count());
        assertEquals(2, meters.find(AgentMeters.SHELL_JOB_DURATION).timers().stream().mapToLong(t -> t.count()).sum());
        meters.getMeters().forEach(meter -> meter.getId().getTags()
                .forEach(tag -> assertTrue(!tag.getValue().contains("secret-label") && !tag.getValue().contains(ok.id()),
                        tag.toString())));
    }

    @Test
    void aRefusedJobIsCountedApartFromAStartedOne() throws Exception {
        JobFixture fixture = new JobFixture(root);
        JobRegistry jobs = fixture.registry(RunAsLauncher.disabled(), JobFixture.LIMITS, new AgentMeters(meters));

        jobs.start("conversation-a", " ", null, "empty");

        assertEquals(0.0, meters.counter(AgentMeters.SHELL_JOB_STARTED).count());
    }
}
