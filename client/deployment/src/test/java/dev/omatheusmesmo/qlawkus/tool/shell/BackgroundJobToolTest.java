package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.dto.JobInfo;
import dev.omatheusmesmo.qlawkus.dto.JobOutput;

/**
 * The tools the model calls: a job belongs to the conversation of the turn that started it, which the tool reads
 * from the delivery context, so a turn in another conversation cannot reach it.
 */
@DisabledOnOs(OS.WINDOWS)
class BackgroundJobToolTest {

    @TempDir
    Path root;

    private final AgentDeliveryContext delivery = new AgentDeliveryContext();
    private JobRegistry registry;
    private BackgroundJobTool tool;

    @BeforeEach
    void setUp() throws Exception {
        registry = new JobFixture(root).registry();
        tool = new BackgroundJobTool(registry, delivery);
        delivery.set("conversation-a", null, null);
    }

    @AfterEach
    void tearDown() {
        registry.stopAll("test");
        delivery.clear();
    }

    @Test
    void theJobBelongsToTheConversationOfTheTurnThatStartedIt() {
        JobInfo started = tool.startJob("sleep 30", null, "mine");

        assertEquals("running", started.state());
        assertEquals(1, tool.listJobs().size());
        delivery.set("conversation-b", null, null);
        assertTrue(tool.listJobs().isEmpty());
        assertEquals("unknown", tool.jobStatus(started.id()).state());
        assertEquals("unknown", tool.stopJob(started.id()).state());
        assertEquals("", tool.jobOutput(started.id(), null, null).text());
    }

    @Test
    void aNegativeOffsetOrSliceSizeReadsFromTheStartWithTheDefaultSize() {
        JobInfo started = tool.startJob("echo hello", null, "quick");
        await().atMost(Duration.ofSeconds(10)).until(() -> !"running".equals(tool.jobStatus(started.id()).state()));

        JobOutput slice = tool.jobOutput(started.id(), -5L, -3);

        assertEquals(0, slice.fromOffset());
        assertEquals("hello\n", slice.text());
    }

    @Test
    void theChatThatAskedForTheJobIsTheOneTold() throws Exception {
        List<String> notices = new CopyOnWriteArrayList<>();
        JobRegistry noticing = new JobFixture(root).registry(JobFixture.LIMITS,
                (providerId, chatId, text) -> notices.add(providerId + "/" + chatId));
        BackgroundJobTool noticingTool = new BackgroundJobTool(noticing, delivery);
        delivery.set("conversation-a", "discord", "chat-9");

        noticingTool.startJob("exit 0", null, "quick");

        await().atMost(Duration.ofSeconds(10)).until(() -> !notices.isEmpty());
        assertEquals(List.of("discord/chat-9"), notices);
    }

    @Test
    void aTurnWithoutAConversationCannotStartAJob() {
        delivery.clear();

        assertEquals("refused", tool.startJob("echo hi", null, "orphan").state());
    }

    @Test
    void theOutputIsReadThroughTheTool() {
        JobInfo started = tool.startJob("echo hello", null, "greeting");
        await().atMost(Duration.ofSeconds(10)).until(() -> !"running".equals(tool.jobStatus(started.id()).state()));

        JobOutput output = tool.jobOutput(started.id(), 0L, 100);

        assertEquals("hello\n", output.text());
        assertTrue(output.finished());
    }
}
