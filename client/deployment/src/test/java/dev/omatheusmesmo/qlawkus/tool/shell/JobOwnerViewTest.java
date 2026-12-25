package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;

/**
 * The owner, unlike the model, sees the jobs of every conversation and can stop any of them by id. The model's own
 * view stays scoped, so nothing here widens what a conversation can reach.
 */
@DisabledOnOs(OS.WINDOWS)
class JobOwnerViewTest {

    @TempDir
    Path root;

    @Test
    void listAllShowsTheJobsOfEveryConversation() throws Exception {
        JobRegistry jobs = new JobFixture(root).registry();
        jobs.start("conversation-a", "sleep 30", null, "first");
        jobs.start("conversation-b", "sleep 30", null, "second");

        List<JobInfo> all = jobs.listAll();

        assertEquals(List.of("first", "second"), all.stream().map(JobInfo::label).toList());
        assertEquals(1, jobs.list("conversation-a").size());
        jobs.stopAll("test");
    }

    @Test
    void stopByIdEndsAJobOfAnyConversation() throws Exception {
        JobRegistry jobs = new JobFixture(root).registry();
        JobInfo started = jobs.start("conversation-a", "sleep 30", null, "long");

        JobInfo stopped = jobs.stopAny(started.id());

        assertEquals("killed", stopped.state());
        assertEquals("killed", jobs.status("conversation-a", started.id()).state());
    }

    @Test
    void stopByAnUnknownIdSaysSoAndChangesNothing() throws Exception {
        JobRegistry jobs = new JobFixture(root).registry();
        JobInfo started = jobs.start("conversation-a", "sleep 30", null, "long");

        JobInfo stopped = jobs.stopAny("no-such-job");

        assertEquals("unknown", stopped.state());
        assertEquals("running", jobs.status("conversation-a", started.id()).state());
        assertTrue(jobs.listAll().size() == 1);
        jobs.stopAll("test");
    }
}
