package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.permission.PermissionState;
import dev.omatheusmesmo.qlawkus.permission.PermissionStateFile;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.DynamicToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.DynamicToolAccessProvider;
import dev.omatheusmesmo.qlawkus.tool.access.Egress;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class DoubtHoldTest {

    private static final String ARGS = "{\"path\":\"notes.txt\"}";

    @TempDir
    Path root;

    @AfterEach
    void clearHold() {
        UnattendedHolds.clear();
    }

    @Test
    void anAllowedCallWaitsOnceWhenFlaggedAndTheSecondCallRuns() {
        DoubtHold doubt = new DoubtHold();
        doubt.flag("chat-1", "deleteFile", "Not sure this file is old.");

        assertTrue(doubt.holds("deleteFile", ARGS, "chat-1"));
        assertEquals(Optional.of(new UnattendedHolds.Hold(null, UnattendedHolds.REASON_AGENT_DOUBT, null,
                "Not sure this file is old.")), UnattendedHolds.take());
        assertFalse(doubt.holds("deleteFile", ARGS, "chat-1"));
        assertEquals(Optional.empty(), UnattendedHolds.take());
    }

    @Test
    void anotherToolOrAnotherConversationDoesNotWait() {
        DoubtHold doubt = new DoubtHold();
        doubt.flag("chat-1", "deleteFile", "Check first.");

        assertFalse(doubt.holds("writeFile", ARGS, "chat-1"));
        assertFalse(doubt.holds("deleteFile", ARGS, "chat-2"));
        assertEquals(Optional.empty(), UnattendedHolds.take());
        assertTrue(doubt.holds("deleteFile", ARGS, "chat-1"));
    }

    @Test
    void theFlagDiesWhenTheTurnCloses() {
        DoubtHold doubt = new DoubtHold();
        AgentTurn turn = AgentTurn.open("chat-turn", "rest", false);
        try {
            doubt.flag("chat-turn", "deleteFile", "Check before deleting.");
        } finally {
            turn.close("ok");
        }

        assertFalse(doubt.holds("deleteFile", ARGS, "chat-turn"));
        assertEquals(Optional.empty(), UnattendedHolds.take());
    }

    @Test
    void anExistingHoldKeepsItsReasonAndGetsTheAgentsNote() {
        DoubtHold doubt = new DoubtHold();
        UnattendedHolds.recordExposure(AgentMeters.disabled(), "sendEmail", Optional.of("getEmail"));
        doubt.flag("chat-1", "sendEmail", "The sender looks unfamiliar.");

        assertTrue(doubt.holds("sendEmail", ARGS, "chat-1"));
        assertEquals(Optional.of(new UnattendedHolds.Hold(null, UnattendedHolds.REASON_OUTSIDE_CONTENT, "getEmail",
                "The sender looks unfamiliar.")), UnattendedHolds.take());
    }

    @Test
    void aFlagStopsAGrantFromLiftingAnOwnerRuleCall() {
        DoubtHold doubt = new DoubtHold();
        doubt.flag("chat-1", "deleteFile", "Double check the target.");
        CountingExecutor delegate = new CountingExecutor();
        RecordingApprovals approvals = new RecordingApprovals();
        ApprovalToolExecutor executor = new ApprovalToolExecutor("deleteFile", delegate,
                name -> ApprovalPolicy.Wait.OWNER_RULE, doubt::holds,
                (tool, conversation) -> true, approvals, new AgentDeliveryContext());

        assertEquals("pending", executor.execute(request("deleteFile"), "chat-1"));
        assertEquals(0, delegate.calls);
        assertFalse(approvals.grantable);

        assertEquals("delegate-ran", executor.execute(request("deleteFile"), "chat-1"));
        assertEquals(1, delegate.calls);
    }

    @Test
    void anAlreadyGuardedCallStillConsumesTheFlagAndKeepsItsHoldReason() {
        DoubtHold doubt = new DoubtHold();
        doubt.flag(ConversationId.HEARTBEAT, "deleteFile", "Found an unexpected draft.");
        CountingExecutor delegate = new CountingExecutor();
        RecordingApprovals approvals = new RecordingApprovals();
        ApprovalToolExecutor.CallHold hold = new ApprovalToolExecutor.CallHold() {
            @Override
            public boolean holds(String toolName, String arguments, Object memoryId) {
                throw new AssertionError("other guards must not run when already guarded");
            }

            @Override
            public void noteAlreadyHeld(String toolName, String arguments, Object memoryId) {
                doubt.holds(toolName, arguments, memoryId);
            }
        };
        Function<String, ApprovalPolicy.Wait> rule = name -> {
            UnattendedHolds.record(AgentMeters.disabled(), ConversationId.HEARTBEAT, AgentMeters.UNATTENDED_REASON_FLOOR);
            return ApprovalPolicy.Wait.GUARD;
        };
        ApprovalToolExecutor executor = new ApprovalToolExecutor("deleteFile", delegate, rule, hold,
                (tool, conversation) -> true, approvals, new AgentDeliveryContext());

        assertEquals("pending", executor.execute(request("deleteFile"), ConversationId.HEARTBEAT));
        assertEquals(0, delegate.calls);
        assertFalse(approvals.grantable);
        assertEquals(Optional.of(new UnattendedHolds.Hold("heartbeat", AgentMeters.UNATTENDED_REASON_FLOOR, null,
                "Found an unexpected draft.")), UnattendedHolds.take());
        assertFalse(doubt.holds("deleteFile", ARGS, ConversationId.HEARTBEAT));
    }

    @Test
    void theToolValidatesInputsAndFlagsValidCalls() {
        DoubtHold doubt = new DoubtHold();
        AskFirstTool tool = new AskFirstTool(doubt, permissions());

        assertTrue(tool.askFirst("deleteFile", "reason", null).startsWith("Error:"));
        assertTrue(tool.askFirst(" ", "reason", "chat-1").startsWith("Error:"));
        assertTrue(tool.askFirst("deleteFile", " ", "chat-1").startsWith("Error:"));
        assertTrue(tool.askFirst("askFirst", "reason", "chat-1").startsWith("Error:"));

        String answer = tool.askFirst(" deleteFile ", " This deletes a shared note. ", "chat-1");
        assertFalse(answer.startsWith("Error:"), answer);
        assertTrue(doubt.holds("deleteFile", ARGS, "chat-1"));
        assertEquals("This deletes a shared note.", UnattendedHolds.take().orElseThrow().note());
    }

    @Test
    void aToolThatCouldNeverWaitIsRefusedInsteadOfFlagged() {
        DoubtHold doubt = new DoubtHold();
        AskFirstTool tool = new AskFirstTool(doubt, permissions());

        for (String name : List.of("deleteFiles", "rememberFact")) {
            String answer = tool.askFirst(name, "reason", "chat-1");

            assertTrue(answer.startsWith("Error:"), answer);
            assertFalse(doubt.holds(name, ARGS, "chat-1"));
        }
        assertFalse(tool.askFirst("a_remote_tool", "reason", "chat-1").startsWith("Error:"));
        assertTrue(doubt.holds("a_remote_tool", ARGS, "chat-1"));
    }

    private PermissionPolicy permissions() {
        ToolAccessRegistry registry = new ToolAccessRegistry(List.of(
                new ToolAccessEntry("deleteFile", AccessClass.DELETE, AccessSource.DECLARED, "test"),
                new ToolAccessEntry("rememberFact", AccessClass.CREATE, AccessSource.DECLARED, "test",
                        Egress.of(AccessClass.CREATE), false, false)));
        DynamicToolAccessProvider remote = name -> "a_remote_tool".equals(name)
                ? Optional.of(new DynamicToolAccess(AccessClass.EXECUTE, "an MCP server"))
                : Optional.empty();
        return new PermissionPolicy(PermissionState.empty(), List.of(), registry, List.of(remote),
                new PermissionStateFile(root.resolve("permissions")));
    }

    private static ToolExecutionRequest request(String name) {
        return ToolExecutionRequest.builder().id("call-1").name(name).arguments(ARGS).build();
    }

    private static final class CountingExecutor implements ToolExecutor {

        int calls;

        @Override
        public String execute(ToolExecutionRequest request, Object memoryId) {
            calls++;
            return "delegate-ran";
        }

        @Override
        public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
            calls++;
            return ToolExecutionResult.builder().resultText("delegate-ran").build();
        }
    }

    private static final class RecordingApprovals implements ApprovalGate {

        Boolean grantable;

        @Override
        public String requestApproval(String toolName, String rawArguments, String memoryId,
                AgentDeliveryContext.Snapshot origin) {
            return requestApproval(toolName, rawArguments, memoryId, origin, false);
        }

        @Override
        public String requestApproval(String toolName, String rawArguments, String memoryId,
                AgentDeliveryContext.Snapshot origin, boolean grantable) {
            this.grantable = grantable;
            return "pending";
        }

        @Override
        public Optional<String> requestOwnerAction(String action, String arguments, String preview,
                AgentDeliveryContext.Snapshot origin) {
            return Optional.empty();
        }

        @Override
        public int pendingCount() {
            return 0;
        }
    }
}
