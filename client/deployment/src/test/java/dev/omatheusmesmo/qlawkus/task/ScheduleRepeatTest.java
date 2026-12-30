package dev.omatheusmesmo.qlawkus.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ProgramMessage;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.RecalledMemory;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Pins {@code repeat} of {@code scheduleTask}: a finished request becomes a scheduled task in one step, with its words and its
 * destination copied when it is scheduled, so a later change to the conversation does not reach the copy.
 */
@QuarkusTest
class ScheduleRepeatTest {

    private static final String RECURRING = "0 0 9 * * ? 2099";
    private static final String CHAT = "telegram:42";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Inject
    @QlawTool
    TaskSchedulerTool tool;

    @Inject
    DynamicTaskScheduler tasks;

    @Inject
    TaskDestinationResolver destinations;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    WorkingMemoryStore memory;

    @Inject
    Scheduler scheduler;

    @Inject
    ScheduledTaskStore store;

    @Inject
    AgentConfig config;

    @InjectMock
    OwnerChatDirectory owners;

    @InjectMock
    TaskProviderAvailability availability;

    @BeforeEach
    void aTelegramChat() {
        delivery.clear();
        when(owners.lastChat(anyString())).thenReturn(Optional.empty());
        when(owners.mostRecent()).thenReturn(Optional.empty());
        when(availability.isAvailable(anyString())).thenReturn(true);
        delivery.set(CHAT, "telegram", "42");
    }

    @AfterEach
    void cancelEverythingAndForgetTheChat() {
        delivery.clear();
        tasks.list().forEach(view -> tasks.cancel(view.task().id()));
        memory.deleteMessages(CHAT);
    }

    @Test
    void theLastFinishedRequestIsCopiedAndALaterChangeToTheConversationDoesNotReachTheCopy() {
        memory.updateMessages(CHAT, List.of(
                UserMessage.from("Summarize the open pull requests of acme/app"),
                AiMessage.from("Three are open."),
                UserMessage.from("Do that every morning at nine")));

        String reply = tool.scheduleTask(null, RECURRING, null, null, null, null, "last");

        assertTrue(reply.startsWith("Scheduled task qlawkus-task-"), reply);
        assertTrue(reply.contains("Summarize the open pull requests of acme/app"), reply);
        memory.updateMessages(CHAT, List.of(UserMessage.from("Something else entirely"),
                AiMessage.from("Done.")));
        ScheduledTask copy = tasks.list().getFirst().task();
        assertEquals("Summarize the open pull requests of acme/app", copy.task());
        assertEquals(CHAT, copy.memoryId());
        assertEquals(new TaskDestination("telegram", "42"), copy.destination());
    }

    @Test
    void recalledMemoriesAndTurnsAProgramStartedAreNotCopied() {
        String recalled = RecalledMemory.template().replace("{{userMessage}}", "Check the build of acme/app")
                .replace("{{contents}}", "- the owner likes short answers");
        memory.updateMessages(CHAT, List.of(
                UserMessage.from(recalled),
                AiMessage.from("The build is green."),
                UserMessage.from(ProgramMessage.SCHEDULED_TASK.opening() + "id) do something"),
                AiMessage.from("Done."),
                UserMessage.from("Repeat that in ten minutes")));

        String reply = tool.scheduleTask(null, null, "10", null, null, null, "last");

        assertTrue(reply.startsWith("Scheduled task"), reply);
        assertEquals("Check the build of acme/app", tasks.list().getFirst().task().task());
    }

    @Test
    void aNewestRequestWithAPictureIsRefusedInsteadOfAnOlderOneBeingCopied() {
        memory.updateMessages(CHAT, List.of(
                UserMessage.from("Check the build"),
                AiMessage.from("Green."),
                UserMessage.from(TextContent.from("What is this?"), ImageContent.from("aGk=", "image/png")),
                AiMessage.from("A build log."),
                UserMessage.from("Repeat that every day")));

        String reply = tool.scheduleTask(null, RECURRING, null, null, null, null, "last");

        assertTrue(reply.startsWith("Error:") && reply.contains("not only text"), reply);
        assertEquals(0, tasks.list().size());
    }

    @Test
    void aRequestThatNeverFinishedIsNotARun() {
        memory.updateMessages(CHAT, List.of(UserMessage.from("Do that every morning")));

        String reply = tool.scheduleTask(null, RECURRING, null, null, null, null, "last");

        assertTrue(reply.startsWith("Error:"), reply);
        assertEquals(0, tasks.list().size());
    }

    @Test
    void theOwnerGivesTheTimeSoExactlyOneTimingIsRequired() {
        memory.updateMessages(CHAT, List.of(UserMessage.from("Check the build"), AiMessage.from("Green.")));

        assertTrue(tool.scheduleTask(null, null, null, null, null, null, "last").startsWith("Error:"));
        assertTrue(tool.scheduleTask(null, RECURRING, "10", null, null, null, "last").startsWith("Error:"));
        assertEquals(0, tasks.list().size());
    }

    @Test
    void aRepeatTakesNoTaskProviderOrValuesBecauseItCopiesThem() {
        memory.updateMessages(CHAT, List.of(UserMessage.from("Check the build"), AiMessage.from("Green.")));

        assertTrue(tool.scheduleTask("Check it", RECURRING, null, null, null, null, "last").startsWith("Error:"));
        assertTrue(tool.scheduleTask(null, RECURRING, null, "discord", null, null, "last").startsWith("Error:"));
        assertTrue(tool.scheduleTask(null, RECURRING, null, null, null, Map.of("a", "b"), "last")
                .startsWith("Error:"));
        assertEquals(0, tasks.list().size());
    }

    @Test
    void aCallThatWaitsIsRefusedBeforeItIsQueuedWhenItCouldOnlyFail() {
        memory.updateMessages(CHAT, List.of(UserMessage.from("Check the build"), AiMessage.from("Green.")));
        ObjectNode call = JSON.createObjectNode().put("repeat", "last").put("cron", RECURRING);

        assertEquals("{\"cron\":\"" + RECURRING + "\",\"task\":\"Check the build\"}",
                tool.settle("scheduleTask", call, CHAT).toString());
        assertThrows(IllegalArgumentException.class,
                () -> tool.settle("scheduleTask", call.deepCopy().put("providerId", "discord"), CHAT));
        assertThrows(IllegalArgumentException.class,
                () -> tool.settle("scheduleTask", call.deepCopy().put("crewTemplate", "audit"), CHAT));
        assertThrows(IllegalArgumentException.class,
                () -> tool.settle("scheduleTask", call.deepCopy().put("task", "Something else"), CHAT));
        ObjectNode plain = JSON.createObjectNode().put("task", "Water the plants").put("inMinutes", "5");
        assertEquals(plain, tool.settle("scheduleTask", plain, CHAT));
        assertEquals(call, tool.settle("cancelScheduledTask", call, CHAT));
    }

    @Test
    void aCrewWorkerCannotScheduleARepeat() {
        delivery.set(ConversationId.crew("0123456789abcdef", "research"), "telegram", "42");

        assertTrue(tool.scheduleTask(null, RECURRING, null, null, null, null, "last").startsWith("Not run"));
    }

    @Test
    void aFinishedCrewOfThisConversationIsCopiedWithItsOwnChat() {
        ScheduledCrewStarter starter = new FinishedCrews(Map.of(
                "crew-1", new PastRun("Compare the three vendors", CHAT, new TaskDestination("discord", "7")),
                "crew-2", new PastRun("Someone else's crew", "discord:9", new TaskDestination("discord", "9"))));
        DynamicTaskScheduler scheduled = new DynamicTaskScheduler(scheduler, null, mock(ConversationLifecycle.class),
                delivery, null, null, config, store, new TaskAudit(null), null, starter);
        TaskSchedulerTool withCrews = new TaskSchedulerTool(scheduled, delivery, destinations, starter, memory);
        try {
            String reply = withCrews.scheduleTask(null, RECURRING, null, null, null, null, "crew-1");

            assertTrue(reply.startsWith("Scheduled task"), reply);
            ScheduledTask copy = scheduled.list().getFirst().task();
            assertEquals("Compare the three vendors", copy.task());
            assertEquals(new TaskDestination("discord", "7"), copy.destination());
            assertTrue(withCrews.scheduleTask(null, RECURRING, null, null, null, null, "crew-2").startsWith("Error:"));
            assertTrue(withCrews.scheduleTask(null, RECURRING, null, null, null, null, "crew-3").startsWith("Error:"));
            assertEquals(1, scheduled.list().size());

            JsonNode held = withCrews.settle("scheduleTask",
                    JSON.createObjectNode().put("repeat", "crew-1").put("cron", RECURRING), CHAT);
            assertEquals("Compare the three vendors", held.path("task").asString());
            assertTrue(withCrews.scheduleTask(held.path("task").asString(), RECURRING, null, null, null, null,
                    held.path("repeat").asString()).startsWith("Scheduled task"));
            assertEquals(List.of("7", "7"),
                    scheduled.list().stream().map(view -> view.task().destination().chatId()).toList());
            assertTrue(withCrews.scheduleTask("Something else", RECURRING, null, null, null, null, "crew-1")
                    .startsWith("Error:"));
        } finally {
            scheduled.list().forEach(view -> scheduled.cancel(view.task().id()));
        }
    }

    private record FinishedCrews(Map<String, PastRun> runs) implements ScheduledCrewStarter {

        @Override
        public void validate(String templateId, Map<String, String> values) {
        }

        @Override
        public String start(String templateId, Map<String, String> values, String memoryId,
                TaskDestination destination) {
            return "crew";
        }

        @Override
        public boolean isActive(String crewId) {
            return false;
        }

        @Override
        public Optional<PastRun> finished(String crewId) {
            return Optional.ofNullable(runs.get(crewId));
        }
    }
}
