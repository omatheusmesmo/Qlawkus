package dev.omatheusmesmo.qlawkus.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.permission.PermissionState;
import dev.omatheusmesmo.qlawkus.permission.PermissionStateFile;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.Egress;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class PlanCommandTest {

    private static final String CHAT = "cmd-chat";

    @TempDir
    Path tempDir;

    private PlanCommand fixture(List<String> executed) {
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.set(CHAT, "telegram", "10", false);
        PermissionPolicy permissions = new PermissionPolicy(PermissionState.empty(), List.of(),
                new ToolAccessRegistry(List.of(
                        new ToolAccessEntry("createStub", AccessClass.CREATE, AccessSource.DECLARED, "Stub",
                                Egress.NEVER))),
                new PermissionStateFile(tempDir.resolve("permissions")));
        WorkingMemoryStore memory = mock(WorkingMemoryStore.class);
        PlanMode mode = new PlanMode(tempDir.resolve("plan-mode.json"), Duration.ofMinutes(30), 30,
                Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC),
                permissions, delivery, memory, event -> {
                }, text -> text, List.of());
        ToolExecutor exec = new ToolExecutor() {
            @Override
            public String execute(ToolExecutionRequest request, Object memoryId) {
                executed.add(request.name());
                return "ok";
            }

            @Override
            public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
                executed.add(request.name());
                return ToolExecutionResult.builder().resultText("ok").build();
            }
        };
        PlanRun run = new PlanRun(mode, permissions, name -> Optional.of(exec), memory, delivery, text -> text);
        return new PlanCommand(mode, run, delivery);
    }

    @Test
    void claimsOnlyPlanCommands() {
        PlanCommand command = fixture(new ArrayList<>());
        assertTrue(command.claims("/plan"));
        assertTrue(command.claims("  /PLAN approve "));
        assertTrue(command.claims("/plan off"));
        assertTrue(command.claims("/plan discard"));
        assertTrue(command.claims("/plan status"));
        assertFalse(command.claims("/planner"));
        assertFalse(command.claims("make a plan"));
        assertFalse(command.claims(null));
    }

    @Test
    void enablesDisablesDiscardsAndApproves() {
        List<String> executed = new ArrayList<>();
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.set(CHAT, "telegram", "10", false);
        PermissionPolicy permissions = new PermissionPolicy(PermissionState.empty(), List.of(),
                new ToolAccessRegistry(List.of(
                        new ToolAccessEntry("createStub", AccessClass.CREATE, AccessSource.DECLARED, "Stub",
                                Egress.NEVER))),
                new PermissionStateFile(tempDir.resolve("permissions")));
        WorkingMemoryStore memory = mock(WorkingMemoryStore.class);
        PlanMode mode = new PlanMode(tempDir.resolve("plan-mode.json"), Duration.ofMinutes(30), 30,
                Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC),
                permissions, delivery, memory, event -> {
                }, text -> text, List.of());
        ToolExecutor exec = new ToolExecutor() {
            @Override
            public String execute(ToolExecutionRequest request, Object memoryId) {
                executed.add(request.name());
                return "ok";
            }

            @Override
            public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
                executed.add(request.name());
                return ToolExecutionResult.builder().resultText("ok").build();
            }
        };
        PlanRun run = new PlanRun(mode, permissions, name -> Optional.of(exec), memory, delivery, text -> text);
        PlanCommand command = new PlanCommand(mode, run, delivery);

        assertTrue(command.handle("/plan").contains("Plan mode is on"));
        assertTrue(mode.isEnabled(CHAT));

        mode.record(CHAT, "createStub", "{}");
        assertTrue(command.handle("/plan status").contains("createStub"));
        assertTrue(command.handle("/plan discard").contains("discarded"));
        assertTrue(executed.isEmpty());

        mode.record(CHAT, "createStub", "{}");
        assertTrue(command.handle("/plan approve").contains("nothing was run"));
        assertTrue(executed.isEmpty());
        String approved = command.handle("/plan approve");
        assertTrue(approved.contains("1/1 steps ran"));
        assertEquals(List.of("createStub"), executed);

        assertTrue(command.handle("/plan off").contains("Plan mode is off"));
        assertFalse(mode.isEnabled(CHAT));
        assertTrue(command.handle("/plan bogus").contains("Usage:"));
        delivery.clear();
    }
}
