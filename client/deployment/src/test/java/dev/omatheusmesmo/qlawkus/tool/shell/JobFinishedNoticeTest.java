package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;

/**
 * The owner hears when a job ends, in the chat that started it, with one fixed line: the label, how it ended and
 * how long it took, never the output. A job the owner or the model stopped, or that no chat started, says nothing.
 */
@DisabledOnOs(OS.WINDOWS)
class JobFinishedNoticeTest {

    private final List<String> notices = new CopyOnWriteArrayList<>();

    @TempDir
    Path root;

    private JobRegistry registry(JobLimits limits) throws Exception {
        return new JobFixture(root).registry(limits,
                (providerId, chatId, text) -> notices.add(providerId + "/" + chatId + ": " + text));
    }

    @Test
    void aJobThatExitsTellsItsChatWithTheCodeAndTheTime() throws Exception {
        JobRegistry jobs = registry(JobFixture.LIMITS);
        JobInfo started = jobs.start("conversation-a", "exit 0", null, "build", "discord", "chat-1");
        awaitEnd(jobs, started);

        await().atMost(Duration.ofSeconds(10)).until(() -> !notices.isEmpty());
        assertEquals(1, notices.size());
        assertTrue(notices.get(0).matches("discord/chat-1: Job \"build\" finished with code 0 after \\d+s\\."), notices.get(0));
    }

    @Test
    void aNonZeroExitSaysSo() throws Exception {
        JobRegistry jobs = registry(JobFixture.LIMITS);
        JobInfo started = jobs.start("conversation-a", "exit 3", null, "tests", "discord", "chat-1");
        awaitEnd(jobs, started);

        await().atMost(Duration.ofSeconds(10)).until(() -> !notices.isEmpty());
        assertTrue(notices.get(0).contains("finished with code 3"), notices.get(0));
    }

    @Test
    void aJobStoppedForRunningTooLongSaysSo() throws Exception {
        JobRegistry jobs = registry(new JobLimits(4, Duration.ofSeconds(1), 16L << 20, Duration.ofHours(1)));
        JobInfo started = jobs.start("conversation-a", "sleep 30", null, "long", "discord", "chat-1");
        awaitEnd(jobs, started);

        await().atMost(Duration.ofSeconds(10)).until(() -> !notices.isEmpty());
        assertTrue(notices.get(0).matches("discord/chat-1: Job \"long\" timed out after \\d+s and was stopped\\."),
                notices.get(0));
    }

    @Test
    void aJobTheOwnerStoppedSaysNothing() throws Exception {
        JobRegistry jobs = registry(JobFixture.LIMITS);
        JobInfo started = jobs.start("conversation-a", "sleep 30", null, "long", "discord", "chat-1");

        jobs.stopAny(started.id());
        awaitEnd(jobs, started);

        Thread.sleep(300);
        assertTrue(notices.isEmpty(), notices.toString());
    }

    @Test
    void aJobNoChatStartedSaysNothing() throws Exception {
        JobRegistry jobs = registry(JobFixture.LIMITS);
        JobInfo started = jobs.start("conversation-a", "exit 0", null, "build");
        awaitEnd(jobs, started);

        Thread.sleep(300);
        assertTrue(notices.isEmpty(), notices.toString());
    }

    @Test
    void theLabelStaysOnOneLine() throws Exception {
        JobRegistry jobs = registry(JobFixture.LIMITS);
        JobInfo started = jobs.start("conversation-a", "exit 0", null, "first\nsecond\r\nthird", "discord", "chat-1");
        awaitEnd(jobs, started);

        await().atMost(Duration.ofSeconds(10)).until(() -> !notices.isEmpty());
        assertFalse(notices.get(0).contains("\n") || notices.get(0).contains("\r"), notices.get(0));
        assertTrue(notices.get(0).contains("first second third"), notices.get(0));
    }

    @Test
    void aNotifierThatFailsDoesNotChangeHowTheJobEnded() throws Exception {
        JobRegistry jobs = new JobFixture(root).registry(JobFixture.LIMITS, (providerId, chatId, text) -> {
            throw new IllegalStateException("delivery is down");
        });
        JobInfo started = jobs.start("conversation-a", "exit 0", null, "build", "discord", "chat-1");
        awaitEnd(jobs, started);

        assertEquals("exited", jobs.status("conversation-a", started.id()).state());
    }

    private static void awaitEnd(JobRegistry jobs, JobInfo started) {
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !"running".equals(jobs.status("conversation-a", started.id()).state()));
    }
}
