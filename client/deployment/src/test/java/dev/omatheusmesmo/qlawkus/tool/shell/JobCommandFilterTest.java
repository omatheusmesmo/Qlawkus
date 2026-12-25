package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;

/**
 * A job answers to the owner's real command rules, not to a copy of them: the allowed patterns of
 * {@code qlawkus.shell.allowlist} let a command start and everything else is refused, the same as for
 * {@code runCommand}.
 */
@DisabledOnOs(OS.WINDOWS)
class JobCommandFilterTest {

    @TempDir
    Path root;

    @Test
    void inAllowlistModeOnlyACommandTheOwnerAllowedStartsAsAJob() throws Exception {
        CommandFilter filter = new CommandFilter(null);
        filter.denylist = List.of();
        filter.allowlistMode = true;
        filter.allowlist = List.of("echo *");
        JobRegistry jobs = new JobFixture(root).registry(filter);

        JobInfo allowed = jobs.start("conversation-a", "echo hello", null, "allowed");
        JobInfo refused = jobs.start("conversation-a", "touch not-allowed", null, "refused");

        assertNotEquals("refused", allowed.state(), allowed.message());
        assertEquals("refused", refused.state());
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !"running".equals(jobs.status("conversation-a", allowed.id()).state()));
        assertEquals(1, jobs.listAll().size());
    }

    @Test
    void aDeniedPatternIsRefusedAsAJob() throws Exception {
        CommandFilter filter = new CommandFilter(null);
        filter.denylist = List.of("sudo *");
        filter.allowlistMode = false;
        filter.allowlist = List.of();
        JobRegistry jobs = new JobFixture(root).registry(filter);

        assertEquals("refused", jobs.start("conversation-a", "sudo ls", null, "denied").state());
        assertEquals(0, jobs.listAll().size());
    }
}
