package dev.omatheusmesmo.qlawkus.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.agent.StreamedToolContext;
import dev.omatheusmesmo.qlawkus.agent.StreamedToolWrapper;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.permission.PermissionState;
import dev.omatheusmesmo.qlawkus.permission.PermissionStateFile;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.ContextBridgingToolExecutor;
import dev.omatheusmesmo.qlawkus.tool.ToolSuccesses;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.Egress;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class PlanStreamingTest {

    private static final String CHAT = "stream-chat";

    @TempDir
    Path tempDir;

    private PermissionPolicy policy() {
        ToolAccessRegistry registry = new ToolAccessRegistry(List.of(
                new ToolAccessEntry("deleteEvent", AccessClass.DELETE, AccessSource.INFERRED, "Calendar.deleteEvent",
                        Egress.NEVER, false, true),
                new ToolAccessEntry("rememberFact", AccessClass.CREATE, AccessSource.DECLARED, "RememberFactTool",
                        Egress.NEVER, false, false),
                new ToolAccessEntry("createOrUpdateSkill", AccessClass.CREATE, AccessSource.INFERRED, "ManageSkillTool",
                        Egress.NEVER, false, false),
                new ToolAccessEntry("searchMemories", AccessClass.READ, AccessSource.INFERRED, "SearchMemoriesTool",
                        Egress.NEVER, false, false)));
        return new PermissionPolicy(PermissionState.empty(), List.of(), registry,
                new PermissionStateFile(tempDir.resolve("permissions")));
    }

    private static StreamedToolContext bridgingContext(AgentDeliveryContext delivery,
            AgentDeliveryContext.Snapshot captured) {
        StreamedToolContext streamed = mock(StreamedToolContext.class);
        when(streamed.enter(any())).thenAnswer(call -> {
            AgentDeliveryContext.Snapshot previous = delivery.snapshot();
            delivery.restore(captured);
            return (StreamedToolContext.Entered) () -> delivery.restore(previous);
        });
        return streamed;
    }

    @Test
    void recordsBothExtensionAndServiceToolsOnStreamingCallbackThreadAndPublishesPlanOnTurnClose() {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        AgentDeliveryContext.Snapshot captured = new AgentDeliveryContext.Snapshot(CHAT, "telegram", "77", null, false,
                "99");
        StreamedToolContext streamed = bridgingContext(delivery, captured);
        WorkingMemoryStore memory = mock(WorkingMemoryStore.class);
        List<WorkflowResultReadyEvent> delivered = new ArrayList<>();

        PlanMode mode = new PlanMode(tempDir.resolve("plan-mode.json"), Duration.ofMinutes(30), 30,
                Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC),
                policy(), delivery, memory, delivered::add, text -> text, List.of());
        mode.enable(CHAT);

        delivery.clear();

        AtomicInteger extensionRuns = new AtomicInteger();
        AtomicInteger rememberRuns = new AtomicInteger();
        AtomicInteger skillRuns = new AtomicInteger();
        AtomicInteger searchRuns = new AtomicInteger();
        ToolSuccesses successes = mock(ToolSuccesses.class);
        StreamedToolWrapper wrapper = new StreamedToolWrapper(streamed, successes, mode);

        AgentTurn turn = AgentTurn.open(CHAT, "telegram", true);
        try {
            ToolExecutor ext = new ContextBridgingToolExecutor(
                    new PlanToolExecutor("deleteEvent", countingExecutor(extensionRuns, "deleted"), mode), streamed);
            InvocationContext ctx = InvocationContext.builder().chatMemoryId(CHAT).build();

            String deleteResult = ext.executeWithContext(
                    ToolExecutionRequest.builder().name("deleteEvent").arguments("{\"id\":\"e1\"}").build(), ctx)
                    .resultText();
            String rememberResult = wrapper.wrap(
                    ToolExecutionRequest.builder().name("rememberFact").arguments("{\"fact\":\"x\"}").build(), ctx,
                    (req, c) -> {
                        rememberRuns.incrementAndGet();
                        return ToolExecutionResult.builder().resultText("stored").build();
                    }, null).resultText();
            String skillResult = wrapper.wrap(
                    ToolExecutionRequest.builder().name("createOrUpdateSkill").arguments("{\"name\":\"s\"}").build(),
                    ctx, (req, c) -> {
                        skillRuns.incrementAndGet();
                        return ToolExecutionResult.builder().resultText("saved").build();
                    }, null).resultText();
            String searchResult = wrapper.wrap(
                    ToolExecutionRequest.builder().name("searchMemories").arguments("{\"query\":\"q\"}").build(), ctx,
                    (req, c) -> {
                        searchRuns.incrementAndGet();
                        return ToolExecutionResult.builder().resultText("found").build();
                    }, null).resultText();

            assertTrue(deleteResult.contains("Recorded as step 1"));
            assertTrue(rememberResult.contains("Recorded as step 2"));
            assertTrue(skillResult.contains("Recorded as step 3"));
            assertEquals("found", searchResult);
            assertEquals(0, extensionRuns.get());
            assertEquals(0, rememberRuns.get());
            assertEquals(0, skillRuns.get());
            assertEquals(1, searchRuns.get());
        } finally {
            turn.close("ok");
            streamed.release(CHAT);
        }

        assertEquals(1, delivered.size());
        assertEquals("telegram", delivered.getFirst().providerId());
        assertEquals("77", delivered.getFirst().chatId());
        assertEquals("99", delivered.getFirst().threadId());
        assertTrue(delivered.getFirst().response().contains("deleteEvent"));
        assertTrue(delivered.getFirst().response().contains("rememberFact"));
        assertTrue(delivered.getFirst().response().contains("createOrUpdateSkill"));
        verify(memory).appendMessages(eq(CHAT), eq(List.of(AiMessage.from(delivered.getFirst().response()))), eq(false));
    }

    @Test
    void unattendedStreamedTurnDoesNotRecordServiceTools() {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        AgentDeliveryContext.Snapshot captured = new AgentDeliveryContext.Snapshot(CHAT, "telegram", "77", null, true);
        StreamedToolContext streamed = bridgingContext(delivery, captured);
        WorkingMemoryStore memory = mock(WorkingMemoryStore.class);
        PlanMode mode = new PlanMode(tempDir.resolve("plan-mode.json"), Duration.ofMinutes(30), 30,
                Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC),
                policy(), delivery, memory, event -> {
                }, text -> text, List.of());
        mode.enable(CHAT);

        delivery.clear();

        StreamedToolWrapper wrapper = new StreamedToolWrapper(streamed, mock(ToolSuccesses.class), mode);
        AtomicInteger runs = new AtomicInteger();
        try {
            String result = wrapper.wrap(
                    ToolExecutionRequest.builder().name("rememberFact").arguments("{\"fact\":\"x\"}").build(),
                    InvocationContext.builder().chatMemoryId(CHAT).build(),
                    (req, c) -> {
                        runs.incrementAndGet();
                        return ToolExecutionResult.builder().resultText("stored").build();
                    }, null).resultText();
            assertEquals("stored", result);
            assertEquals(1, runs.get());
            assertTrue(mode.pending(CHAT).isEmpty());
        } finally {
            streamed.release(CHAT);
        }
    }

    private static ToolExecutor countingExecutor(AtomicInteger count, String answer) {
        return new ToolExecutor() {
            @Override
            public String execute(ToolExecutionRequest request, Object memoryId) {
                count.incrementAndGet();
                return answer;
            }

            @Override
            public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
                count.incrementAndGet();
                return ToolExecutionResult.builder().resultText(answer).build();
            }
        };
    }
}
