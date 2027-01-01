package dev.omatheusmesmo.qlawkus.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPolicy;
import dev.omatheusmesmo.qlawkus.approval.ApprovalToolExecutor;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.permission.PermissionState;
import dev.omatheusmesmo.qlawkus.permission.PermissionStateFile;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.Egress;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class PlanRunTest {

    private static final String CHAT = "chat-run";
    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot(CHAT, "telegram", "10");

    @TempDir
    Path tempDir;

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        private MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advance(Duration delta) {
            current.updateAndGet(now -> now.plus(delta));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }

    private PermissionPolicy policy(PermissionState state) {
        ToolAccessRegistry registry = new ToolAccessRegistry(List.of(
                entry("createStub", AccessClass.CREATE),
                entry("updateStub", AccessClass.UPDATE),
                entry("deleteStub", AccessClass.DELETE),
                entry("sendStub", AccessClass.SEND)));
        return new PermissionPolicy(state, List.of(), registry, new PermissionStateFile(tempDir.resolve("permissions")));
    }

    private static ToolAccessEntry entry(String tool, AccessClass accessClass) {
        return new ToolAccessEntry(tool, accessClass, AccessSource.DECLARED, "Stub." + tool, Egress.of(accessClass));
    }

    private PlanMode planMode(PermissionPolicy permissions, AgentDeliveryContext delivery, Clock clock,
            WorkingMemoryStore memory) {
        return new PlanMode(tempDir.resolve("plan-mode.json"), Duration.ofMinutes(30), 30, clock, permissions,
                delivery, memory, event -> {
                }, text -> text.replace("secret-value", "[redacted]"), List.of());
    }

    @Test
    void runsStepsInOrderThroughGuardedExecutorsAndAppendsReportWithoutCompletingTurn() {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.restore(ORIGIN);
        PermissionPolicy permissions = policy(PermissionState.empty());
        WorkingMemoryStore memory = mock(WorkingMemoryStore.class);
        PlanMode mode = planMode(permissions, delivery, Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC),
                memory);
        mode.enable(CHAT);

        List<String> order = new ArrayList<>();
        Map<String, ToolExecutor> guarded = new HashMap<>();
        guarded.put("createStub", new PlanToolExecutor("createStub", recordingExecutor(order, "createStub", "created"), mode));
        guarded.put("updateStub", new PlanToolExecutor("updateStub", recordingExecutor(order, "updateStub", "updated"), mode));

        mode.record(CHAT, "createStub", "{\"n\":1}");
        mode.record(CHAT, "updateStub", "{\"n\":2}");

        PlanRun run = new PlanRun(mode, permissions, name -> Optional.ofNullable(guarded.get(name)), memory, delivery,
                text -> text);
        PlanRun.Result result = approve(run, mode);

        assertEquals(PlanRun.Status.COMPLETED, result.status());
        assertEquals(List.of("createStub", "updateStub"), order);
        assertTrue(result.report().contains("2/2 steps ran"));
        assertTrue(mode.pending(CHAT).isEmpty());
        assertTrue(result.report().contains("createStub - ran (created)"), result.report());
        verify(memory).appendMessages(CHAT, List.of(AiMessage.from("""
                Plan executed (2/2 steps ran):
                1. createStub - ran
                2. updateStub - ran""")), false);

        PlanRun.Result second = approve(run, mode);
        assertEquals(PlanRun.Status.NONE, second.status());
        assertEquals(List.of("createStub", "updateStub"), order);
        delivery.clear();
    }

    @Test
    void denyCellStopsExecutionAndReportsWhatRanAndWhatDidNot() {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.restore(ORIGIN);
        PermissionState denied = PermissionState.empty().withDefault(AccessClass.DELETE, PermissionLevel.DENY);
        PermissionPolicy permissions = policy(denied);
        WorkingMemoryStore memory = mock(WorkingMemoryStore.class);
        PlanMode mode = planMode(permissions, delivery, Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC),
                memory);
        mode.enable(CHAT);

        List<String> order = new ArrayList<>();
        Map<String, ToolExecutor> guarded = Map.of(
                "createStub", recordingExecutor(order, "createStub", "created"),
                "deleteStub", recordingExecutor(order, "deleteStub", "deleted"),
                "sendStub", recordingExecutor(order, "sendStub", "sent"));
        mode.record(CHAT, "createStub", "{}");
        mode.record(CHAT, "deleteStub", "{}");
        mode.record(CHAT, "sendStub", "{}");

        PlanRun run = new PlanRun(mode, permissions, name -> Optional.ofNullable(guarded.get(name)), memory, delivery,
                text -> text);
        PlanRun.Result result = approve(run, mode);

        assertEquals(PlanRun.Status.DENIED, result.status());
        assertEquals(List.of("createStub"), order);
        assertEquals(PlanRun.StepStatus.RAN, result.steps().get(0).status());
        assertEquals(PlanRun.StepStatus.DENIED, result.steps().get(1).status());
        assertEquals(PlanRun.StepStatus.NOT_RUN, result.steps().get(2).status());
        assertTrue(result.report().contains("denied"));
        assertTrue(result.report().contains("not run"));
        verify(memory).appendMessages(eq(CHAT), any(List.class), eq(false));
        delivery.clear();
    }

    @Test
    void askCellQueuesApprovalAndStopsRemainingSteps() {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.restore(ORIGIN);
        PermissionState askSend = PermissionState.empty().withDefault(AccessClass.SEND, PermissionLevel.ASK);
        PermissionPolicy permissions = policy(askSend);
        WorkingMemoryStore memory = mock(WorkingMemoryStore.class);
        PlanMode mode = planMode(permissions, delivery, Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC),
                memory);
        mode.enable(CHAT);

        ApprovalGate gate = mock(ApprovalGate.class);
        when(gate.requestApproval(eq("sendStub"), any(), eq(CHAT), any(), eq(true)))
                .thenAnswer(call -> {
                    ToolCallOutcome.report(ToolOutcome.HELD);
                    return "Not run: needs approval.";
                });

        List<String> order = new ArrayList<>();
        ToolExecutor sendGuarded = new ApprovalToolExecutor("sendStub",
                recordingExecutor(order, "sendStub", "sent"),
                tool -> ApprovalPolicy.Wait.OWNER_RULE,
                ApprovalToolExecutor.CallHold.NONE,
                (tool, conv) -> false,
                gate,
                delivery);
        Map<String, ToolExecutor> guarded = Map.of(
                "createStub", recordingExecutor(order, "createStub", "created"),
                "sendStub", sendGuarded,
                "updateStub", recordingExecutor(order, "updateStub", "updated"));

        mode.record(CHAT, "createStub", "{}");
        mode.record(CHAT, "sendStub", "{\"to\":\"alice@example.com\"}");
        mode.record(CHAT, "updateStub", "{}");

        PlanRun run = new PlanRun(mode, permissions, name -> Optional.ofNullable(guarded.get(name)), memory, delivery,
                text -> text);
        PlanRun.Result result = approve(run, mode);

        assertEquals(PlanRun.Status.PAUSED_FOR_APPROVAL, result.status());
        assertEquals(List.of("createStub"), order);
        verify(gate).requestApproval(eq("sendStub"), any(), eq(CHAT), any(), eq(true));
        assertEquals(PlanRun.StepStatus.RAN, result.steps().get(0).status());
        assertEquals(PlanRun.StepStatus.WAITING_APPROVAL, result.steps().get(1).status());
        assertEquals(PlanRun.StepStatus.NOT_RUN, result.steps().get(2).status());
        delivery.clear();
    }

    @Test
    void failureStopsRemainingStepsAndRedactsDetail() {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.restore(ORIGIN);
        PermissionPolicy permissions = policy(PermissionState.empty());
        WorkingMemoryStore memory = mock(WorkingMemoryStore.class);
        PlanMode mode = planMode(permissions, delivery, Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC),
                memory);
        mode.enable(CHAT);

        List<String> order = new ArrayList<>();
        ToolExecutor failing = new ToolExecutor() {
            @Override
            public String execute(ToolExecutionRequest request, Object memoryId) {
                throw new IllegalStateException("boom secret-value");
            }

            @Override
            public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
                throw new IllegalStateException("boom secret-value");
            }
        };
        Map<String, ToolExecutor> guarded = Map.of(
                "createStub", recordingExecutor(order, "createStub", "created"),
                "updateStub", failing,
                "sendStub", recordingExecutor(order, "sendStub", "sent"));

        mode.record(CHAT, "createStub", "{}");
        mode.record(CHAT, "updateStub", "{}");
        mode.record(CHAT, "sendStub", "{}");

        PlanRun run = new PlanRun(mode, permissions, name -> Optional.ofNullable(guarded.get(name)), memory, delivery,
                text -> text.replace("secret-value", "[redacted]"));
        PlanRun.Result result = approve(run, mode);

        assertEquals(PlanRun.Status.FAILED, result.status());
        assertEquals(List.of("createStub"), order);
        assertEquals(PlanRun.StepStatus.FAILED, result.steps().get(1).status());
        assertEquals(PlanRun.StepStatus.NOT_RUN, result.steps().get(2).status());
        assertFalse(result.report().contains("secret-value"));
        assertTrue(result.report().contains("[redacted]"));
        delivery.clear();
    }

    @Test
    void discardAndExpiryRunNothing() {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.restore(ORIGIN);
        MutableClock clock = new MutableClock(Instant.parse("2026-06-01T12:00:00Z"));
        PermissionPolicy permissions = policy(PermissionState.empty());
        WorkingMemoryStore memory = mock(WorkingMemoryStore.class);
        PlanMode mode = planMode(permissions, delivery, clock, memory);
        mode.enable(CHAT);

        List<String> order = new ArrayList<>();
        PlanRun run = new PlanRun(mode, permissions, name -> Optional.of(recordingExecutor(order, name, "ok")),
                memory, delivery, text -> text);

        mode.record(CHAT, "createStub", "{}");
        assertEquals(PlanMode.DiscardResult.DISCARDED, mode.discard(CHAT));
        assertEquals(PlanRun.Status.NONE, approve(run, mode).status());
        assertTrue(order.isEmpty());

        mode.record(CHAT, "updateStub", "{}");
        clock.advance(Duration.ofMinutes(31));
        PlanRun.Result expired = approve(run, mode);
        assertEquals(PlanRun.Status.EXPIRED, expired.status());
        assertTrue(order.isEmpty());
        verify(memory, never()).appendMessages(any(), any(), anyBoolean());
        delivery.clear();
    }

    @Test
    void stepAddedAfterThePlanWasShownIsNeverApprovedUnseen() {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.restore(ORIGIN);
        PermissionPolicy permissions = policy(PermissionState.empty());
        PlanMode mode = planMode(permissions, delivery, Clock.systemUTC(), mock(WorkingMemoryStore.class));
        mode.enable(CHAT);
        List<String> order = new ArrayList<>();
        PlanRun run = new PlanRun(mode, permissions, name -> Optional.of(recordingExecutor(order, name, "ok")),
                mock(WorkingMemoryStore.class), delivery, text -> text);

        mode.record(CHAT, "createStub", "{}");
        assertEquals(PlanRun.Status.CHANGED, run.approve(CHAT, mode.shownVersion(CHAT), ORIGIN).status());

        mode.record(CHAT, "deleteStub", "{}");
        PlanRun.Result changed = run.approve(CHAT, mode.shownVersion(CHAT), ORIGIN);
        assertEquals(PlanRun.Status.CHANGED, changed.status());
        assertTrue(changed.report().contains("deleteStub"), changed.report());
        assertTrue(order.isEmpty());

        assertEquals(PlanRun.Status.COMPLETED, run.approve(CHAT, mode.shownVersion(CHAT), ORIGIN).status());
        assertEquals(List.of("createStub", "deleteStub"), order);
        delivery.clear();
    }

    private static PlanRun.Result approve(PlanRun run, PlanMode mode) {
        mode.show(CHAT);
        return run.approve(CHAT, mode.shownVersion(CHAT), ORIGIN);
    }

    private static ToolExecutor recordingExecutor(List<String> order, String name, String result) {
        return new ToolExecutor() {
            @Override
            public String execute(ToolExecutionRequest request, Object memoryId) {
                order.add(name);
                return result;
            }

            @Override
            public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
                order.add(name);
                return ToolExecutionResult.builder().resultText(result).build();
            }
        };
    }
}
