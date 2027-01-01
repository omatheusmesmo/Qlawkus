package dev.omatheusmesmo.qlawkus.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPolicy;
import dev.omatheusmesmo.qlawkus.approval.ApprovalToolExecutor;
import dev.omatheusmesmo.qlawkus.approval.DoubtHold;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.permission.PermissionState;
import dev.omatheusmesmo.qlawkus.permission.PermissionStateFile;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.Egress;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class PlanToolExecutorTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final String CHAT_A = "chat-a";
    private static final String CHAT_B = "chat-b";

    @TempDir
    Path tempDir;

    private PermissionPolicy policy() {
        ToolAccessRegistry registry = new ToolAccessRegistry(List.of(
                entry("readStub", AccessClass.READ),
                entry("openToolkit", AccessClass.READ),
                entry("createStub", AccessClass.CREATE),
                entry("updateStub", AccessClass.UPDATE),
                entry("deleteStub", AccessClass.DELETE),
                entry("sendStub", AccessClass.SEND),
                entry("execStub", AccessClass.EXECUTE)));
        return new PermissionPolicy(PermissionState.empty(), List.of(), registry,
                new PermissionStateFile(tempDir.resolve("permissions")));
    }

    private PlanMode newPlanMode(PermissionPolicy permissions, AgentDeliveryContext delivery, int maxSteps) {
        return new PlanMode(tempDir.resolve("plan-mode.json"), Duration.ofMinutes(30), maxSteps,
                Clock.fixed(NOW, ZoneOffset.UTC), permissions, delivery, mock(WorkingMemoryStore.class),
                event -> {
                }, text -> text.replace("secret-token-123", "[redacted]"), List.of());
    }

    private static ToolAccessEntry entry(String tool, AccessClass accessClass) {
        return new ToolAccessEntry(tool, accessClass, AccessSource.DECLARED, "Stub." + tool, Egress.of(accessClass));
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

    @Test
    void recordsNonReadAndUnclassifiedToolsAndRunsReads() {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.set(CHAT_A, "telegram", "100", false);
        PlanMode planMode = newPlanMode(policy(), delivery, 30);
        planMode.enable(CHAT_A);

        AtomicInteger readRuns = new AtomicInteger();
        AtomicInteger kitRuns = new AtomicInteger();
        AtomicInteger createRuns = new AtomicInteger();
        AtomicInteger updateRuns = new AtomicInteger();
        AtomicInteger deleteRuns = new AtomicInteger();
        AtomicInteger sendRuns = new AtomicInteger();
        AtomicInteger execRuns = new AtomicInteger();
        AtomicInteger unknownRuns = new AtomicInteger();

        assertEquals("read-ok", execute(planMode, "readStub", "{}", CHAT_A, readRuns));
        assertEquals("kit-ok", execute(planMode, "openToolkit", "{\"toolkit\":\"calendar\"}", CHAT_A, kitRuns));

        String createMsg = execute(planMode, "createStub", "{\"title\":\"a\"}", CHAT_A, createRuns);
        String updateMsg = execute(planMode, "updateStub", "{\"id\":\"1\"}", CHAT_A, updateRuns);
        String deleteMsg = execute(planMode, "deleteStub", "{\"id\":\"1\"}", CHAT_A, deleteRuns);
        String sendMsg = execute(planMode, "sendStub", "{\"to\":\"bob@example.com\"}", CHAT_A, sendRuns);
        String execMsg = execute(planMode, "execStub", "{\"cmd\":\"echo hi\"}", CHAT_A, execRuns);
        String unknownMsg = execute(planMode, "mcpUnknown", "{\"x\":1}", CHAT_A, unknownRuns);

        assertEquals(1, readRuns.get());
        assertEquals(1, kitRuns.get());
        assertEquals(0, createRuns.get());
        assertEquals(0, updateRuns.get());
        assertEquals(0, deleteRuns.get());
        assertEquals(0, sendRuns.get());
        assertEquals(0, execRuns.get());
        assertEquals(0, unknownRuns.get());

        assertTrue(createMsg.contains("Recorded as step 1"));
        assertTrue(updateMsg.contains("Recorded as step 2"));
        assertTrue(deleteMsg.contains("Recorded as step 3"));
        assertTrue(sendMsg.contains("Recorded as step 4"));
        assertTrue(execMsg.contains("Recorded as step 5"));
        assertTrue(unknownMsg.contains("Recorded as step 6"));

        PendingPlan plan = planMode.pending(CHAT_A).orElseThrow();
        assertEquals(List.of("createStub", "updateStub", "deleteStub", "sendStub", "execStub", "mcpUnknown"),
                plan.steps().stream().map(PlanStep::tool).toList());
        delivery.clear();
    }

    @Test
    void recordedCallNeverReachesApprovalGateOrConsumesDoubtHold() {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.set(CHAT_A, "telegram", "100", false);
        PlanMode planMode = newPlanMode(policy(), delivery, 30);
        planMode.enable(CHAT_A);

        DoubtHold doubtHold = new DoubtHold();
        AgentTurn turn = AgentTurn.open(CHAT_A, "telegram", false);
        try {
            doubtHold.flag(CHAT_A, "deleteStub", "double check this delete");

            ApprovalGate gate = mock(ApprovalGate.class);
            AtomicInteger delegateRuns = new AtomicInteger();
            ToolExecutor approval = new ApprovalToolExecutor("deleteStub",
                    countingExecutor(delegateRuns, "deleted"),
                    tool -> ApprovalPolicy.Wait.OWNER_RULE,
                    doubtHold::holds,
                    (tool, conv) -> false,
                    gate,
                    delivery);
            ToolExecutor planned = new PlanToolExecutor("deleteStub", approval, planMode);

            ToolExecutionRequest request = ToolExecutionRequest.builder()
                    .name("deleteStub")
                    .arguments("{\"id\":\"42\"}")
                    .build();
            InvocationContext context = InvocationContext.builder().chatMemoryId(CHAT_A).build();
            String result = planned.executeWithContext(request, context).resultText();

            assertTrue(result.contains("Recorded as step 1"));
            assertEquals(0, delegateRuns.get());
            verify(gate, never()).requestApproval(any(), any(), any(), any(), anyBoolean());
            assertTrue(doubtHold.holds("deleteStub", "{\"id\":\"42\"}", CHAT_A),
                    "recorded call must not consume the DoubtHold flag");
        } finally {
            turn.close("ok");
            delivery.clear();
        }
    }

    @Test
    void scopedPerConversationAndSkipsUnattendedTurns() {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        PlanMode planMode = newPlanMode(policy(), delivery, 30);
        planMode.enable(CHAT_A);

        AtomicInteger runsB = new AtomicInteger();
        delivery.set(CHAT_B, "telegram", "200", false);
        assertEquals("ran", execute(planMode, "deleteStub", "{}", CHAT_B, runsB));
        assertEquals(1, runsB.get());
        assertTrue(planMode.pending(CHAT_B).isEmpty());

        AtomicInteger runsUnattended = new AtomicInteger();
        delivery.set(CHAT_A, "telegram", "100", true);
        assertEquals("ran", execute(planMode, "deleteStub", "{}", CHAT_A, runsUnattended));
        assertEquals(1, runsUnattended.get());
        assertTrue(planMode.pending(CHAT_A).isEmpty());
        delivery.clear();
    }

    @Test
    void switchPersistsAcrossRestartButRecordedStepsDoNot() {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.set(CHAT_A, "telegram", "100", false);
        PermissionPolicy permissions = policy();

        PlanMode first = newPlanMode(permissions, delivery, 30);
        assertTrue(first.enable(CHAT_A));
        AtomicInteger runs = new AtomicInteger();
        execute(first, "createStub", "{\"title\":\"a\"}", CHAT_A, runs);
        assertEquals(1, first.pending(CHAT_A).orElseThrow().steps().size());

        PlanMode restarted = newPlanMode(permissions, delivery, 30);
        assertTrue(restarted.isEnabled(CHAT_A));
        assertEquals(Optional.empty(), restarted.pending(CHAT_A));
        delivery.clear();
    }

    @Test
    void enforcesMaxStepsFlagsDependentArgumentsAndRedactsRenderedText() {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.set(CHAT_A, "telegram", "100", false);
        PlanMode planMode = newPlanMode(policy(), delivery, 2);
        planMode.enable(CHAT_A);

        AtomicInteger runs = new AtomicInteger();
        execute(planMode, "createStub", "{\"token\":\"secret-token-123\"}", CHAT_A, runs);
        execute(planMode, "updateStub", "{\"id\":\"<id from step 1>\",\"note\":\"" + "x".repeat(400) + "\"}",
                CHAT_A, runs);
        String refused = execute(planMode, "deleteStub", "{\"id\":\"3\"}", CHAT_A, runs);

        assertEquals(0, runs.get());
        assertTrue(refused.contains("maximum"));
        PendingPlan plan = planMode.pending(CHAT_A).orElseThrow();
        assertEquals(2, plan.steps().size());
        assertFalse(plan.steps().get(0).mayDiffer());
        assertTrue(plan.steps().get(1).mayDiffer());

        String text = planMode.render(plan);
        assertFalse(text.contains("secret-token-123"));
        assertTrue(text.contains("[redacted]"));
        assertTrue(text.contains("may differ at run time"));
        assertTrue(text.contains("/plan approve"));
        assertTrue(text.contains("/plan discard"));
        assertTrue(text.length() < 1200);
        delivery.clear();
    }

    @Test
    void longPlanStillListsEveryStep() {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.set(CHAT_A, "telegram", "100", false);
        PlanMode planMode = newPlanMode(policy(), delivery, 40);
        planMode.enable(CHAT_A);

        AtomicInteger runs = new AtomicInteger();
        for (int i = 0; i < 40; i++) {
            execute(planMode, "updateStub", "{\"id\":\"" + i + "\",\"body\":\"" + "a".repeat(300) + "\"}",
                    CHAT_A, runs);
        }
        String text = planMode.render(planMode.pending(CHAT_A).orElseThrow());
        assertTrue(text.length() <= PlanText.MAX_PLAN_CHARS, text);
        for (int step = 1; step <= 40; step++) {
            assertTrue(text.contains("\n" + step + ". updateStub - "), "step " + step + " is not shown:\n" + text);
        }
        delivery.clear();
    }

    private static String execute(PlanMode planMode, String tool, String args, String conversation,
            AtomicInteger runs) {
        PlanToolExecutor executor = new PlanToolExecutor(tool, countingExecutor(runs, tool.equals("openToolkit")
                ? "kit-ok"
                : tool.equals("readStub") ? "read-ok" : "ran"), planMode);
        ToolExecutionRequest request = ToolExecutionRequest.builder().name(tool).arguments(args).build();
        InvocationContext context = InvocationContext.builder().chatMemoryId(conversation).build();
        return executor.executeWithContext(request, context).resultText();
    }
}
