package dev.omatheusmesmo.qlawkus.tool.shell;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;
import dev.omatheusmesmo.qlawkus.dto.JobOutput;
import dev.omatheusmesmo.qlawkus.dto.SecurityResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * A job is no way around the shell rules and belongs to the conversation that started it: the command filter and
 * the workspace confinement apply to it, and another conversation can neither see, read nor stop it.
 */
@DisabledOnOs(OS.WINDOWS)
class JobAccessTest {

    @TempDir
    Path root;

    private JobFixture fixture;
    private JobRegistry jobs;

    @BeforeEach
    void setUp() throws Exception {
        fixture = new JobFixture(root);
        jobs = fixture.registry();
    }

    @Test
    void aCommandTheFilterBlocksIsRefusedAndNeverStarted() {
        when(fixture.filter.check(eq("rm -rf /"))).thenReturn(new SecurityResult(true, "denied", "rm -rf /*", "denylist"));

        JobInfo refused = jobs.start("conversation-a", "rm -rf /", null, "wipe");

        assertEquals("refused", refused.state());
        assertTrue(refused.message().contains("denied"), refused.message());
        assertTrue(jobs.list("conversation-a").isEmpty());
    }

    @Test
    void aWorkdirOutsideTheWorkspaceIsRefused() {
        JobInfo refused = jobs.start("conversation-a", "pwd", "/etc", "outside");

        assertEquals("refused", refused.state());
        assertTrue(jobs.list("conversation-a").isEmpty());
    }

    @Test
    void aJobNeedsAConversationToBelongTo() {
        assertEquals("refused", jobs.start(null, "echo hi", null, "orphan").state());
        assertEquals("refused", jobs.start(" ", "echo hi", null, "orphan").state());
    }

    @Test
    void anotherConversationCannotSeeReadOrStopAJob() {
        JobInfo started = jobs.start("conversation-a", "sleep 30", null, "mine");

        assertTrue(jobs.list("conversation-b").isEmpty());
        assertEquals(1, jobs.list("conversation-a").size());
        JobInfo status = jobs.status("conversation-b", started.id());
        JobOutput output = jobs.output("conversation-b", started.id(), 0L, null);
        JobInfo stopped = jobs.stop("conversation-b", started.id());

        assertEquals("unknown", status.state());
        assertEquals("", output.text());
        assertEquals("unknown", stopped.state());
        assertEquals("running", jobs.status("conversation-a", started.id()).state());
        jobs.stopAll("test");
    }

    @Test
    void anUnknownIdLooksTheSameAsAnotherConversationsId() {
        JobInfo started = jobs.start("conversation-a", "sleep 30", null, "mine");

        JobInfo foreign = jobs.status("conversation-b", started.id());
        JobInfo missing = jobs.status("conversation-b", "does-not-exist");

        assertEquals(missing.state(), foreign.state());
        assertEquals(missing.message(), foreign.message());
        jobs.stopAll("test");
    }

    @Test
    void theIdIsNotGuessable() {
        JobInfo first = jobs.start("conversation-a", "true", null, "one");
        JobInfo second = jobs.start("conversation-a", "true", null, "two");

        assertTrue(first.id().length() >= 16, first.id());
        assertTrue(!first.id().equals(second.id()));
        assertTrue(first.id().matches("[A-Za-z0-9_-]+"), first.id());
        await().atMost(Duration.ofSeconds(10)).until(() -> jobs.listAll().stream().noneMatch(job -> "running".equals(job.state())));
    }
}
