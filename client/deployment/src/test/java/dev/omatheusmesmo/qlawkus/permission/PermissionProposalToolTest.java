package dev.omatheusmesmo.qlawkus.permission;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class PermissionProposalToolTest {

    private static final ToolAccessRegistry REGISTRY = new ToolAccessRegistry(List.of(
            new ToolAccessEntry("deleteEvent", AccessClass.DELETE, AccessSource.INFERRED,
                    "dev.omatheusmesmo.qlawkus.tools.google.calendar.CalendarTool#deleteEvent"),
            new ToolAccessEntry("sendEmail", AccessClass.SEND, AccessSource.INFERRED,
                    "dev.omatheusmesmo.qlawkus.tools.google.gmail.GmailTool#sendEmail")));

    @TempDir
    Path root;

    private RecordingGate gate;
    private PermissionPolicy policy;
    private PermissionService service;
    private AgentDeliveryContext delivery;
    private PermissionProposalTool tool;

    @BeforeEach
    void setUp() {
        gate = new RecordingGate();
        PermissionStateFile file = new PermissionStateFile(root.resolve("permissions"));
        policy = new PermissionPolicy(PermissionState.empty(), List.of(), REGISTRY, file);
        Clock clock = Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), ZoneOffset.UTC);
        service = new PermissionService(policy, file,
                new TemporaryGrants(new PermissionAuditLog(root.resolve("permissions"), 10), clock,
                        Duration.ofHours(1), policy, conversation -> true),
                gate, ignored -> Optional.empty(), clock);
        delivery = new AgentDeliveryContext();
        delivery.set("conv-77", "telegram", "77");
        tool = new PermissionProposalTool(service, delivery);
    }

    @Test
    void proposesCellDefaultToolPresetAndResetChangesWithClearPendingResponses() {
        String cellReply = tool.proposePermissionChange("cell", "calendar", "delete", null, "ask", null);
        assertTrue(cellReply.contains(gate.requests.get(0).id()), cellReply);
        assertTrue(cellReply.contains("NOT been applied"), cellReply);
        assertEquals(PermissionLevel.ALLOW, policy.levelOf("deleteEvent"));

        String defaultReply = tool.proposePermissionChange("cell", "default", "send", null, "ask", null);
        assertTrue(defaultReply.contains(gate.requests.get(1).id()), defaultReply);
        assertEquals(PermissionLevel.ALLOW, policy.levelOf("sendEmail"));

        String toolReply = tool.proposePermissionChange("tool", null, null, "deleteEvent", "deny", null);
        assertTrue(toolReply.contains(gate.requests.get(2).id()), toolReply);
        assertEquals(PermissionLevel.ALLOW, policy.levelOf("deleteEvent"));

        String presetReply = tool.proposePermissionChange("preset", null, null, null, null, "readonly");
        assertTrue(presetReply.contains(gate.requests.get(3).id()), presetReply);
        assertEquals(PermissionLevel.ALLOW, policy.levelOf("deleteEvent"));

        service.set("calendar", "delete", "deny", PermissionService.Actor.admin("admin"),
                new AgentDeliveryContext.Snapshot(null, null, null));
        String resetReply = tool.proposePermissionChange("reset", null, null, null, null, null);
        assertTrue(resetReply.contains(gate.requests.get(4).id()), resetReply);
        assertEquals(PermissionLevel.DENY, policy.levelOf("deleteEvent"));
    }

    @Test
    void reportsUnchangedAndServiceRejectionsWithoutCreatingRequests() {
        String unchanged = tool.proposePermissionChange("cell", "calendar", "delete", null, "allow", null);
        assertTrue(unchanged.toLowerCase().contains("already"), unchanged);
        assertTrue(gate.requests.isEmpty());

        String invalidGroup = tool.proposePermissionChange("cell", "unknown", "delete", null, "ask", null);
        assertTrue(invalidGroup.toLowerCase().contains("rejected"), invalidGroup);
        assertTrue(gate.requests.isEmpty());

        gate.refuse = true;
        String fullQueue = tool.proposePermissionChange("cell", "calendar", "delete", null, "ask", null);
        assertTrue(fullQueue.toLowerCase().contains("rejected"), fullQueue);
        assertTrue(fullQueue.contains("too many requests"), fullQueue);
    }

    @Test
    void rejectsMissingOrConflictingParametersWithoutThrowing() {
        assertRejected(tool.proposePermissionChange(null, "calendar", "delete", null, "ask", null), "kind");
        assertRejected(tool.proposePermissionChange("bogus", null, null, null, null, null), "kind");
        assertRejected(tool.proposePermissionChange("cell", null, "delete", null, "ask", null), "group");
        assertRejected(tool.proposePermissionChange("cell", "calendar", null, null, "ask", null), "operation");
        assertRejected(tool.proposePermissionChange("cell", "calendar", "delete", null, null, null), "level");
        assertRejected(tool.proposePermissionChange("cell", "calendar", "delete", "deleteEvent", "ask", null), "tool");
        assertRejected(tool.proposePermissionChange("cell", "calendar", "delete", null, "ask", "readonly"), "preset");
        assertRejected(tool.proposePermissionChange("tool", null, null, null, "ask", null), "tool");
        assertRejected(tool.proposePermissionChange("tool", null, null, "deleteEvent", null, null), "level");
        assertRejected(tool.proposePermissionChange("tool", "calendar", null, "deleteEvent", "ask", null), "group");
        assertRejected(tool.proposePermissionChange("preset", null, null, null, null, null), "preset");
        assertRejected(tool.proposePermissionChange("preset", null, null, null, "ask", "readonly"), "level");
        assertRejected(tool.proposePermissionChange("reset", "calendar", null, null, null, null), "reset");
        assertRejected(tool.proposePermissionChange("reset", null, null, null, null, "readonly"), "reset");
        assertTrue(gate.requests.isEmpty());
    }

    private static void assertRejected(String reply, String expectedWord) {
        assertFalse(reply.contains("NOT been applied"), reply);
        assertTrue(reply.toLowerCase().contains(expectedWord), reply);
    }

    private static final class RecordingGate implements ApprovalGate {
        final List<Recorded> requests = new ArrayList<>();
        boolean refuse;

        record Recorded(String id, String action, String arguments, String preview) {
        }

        @Override
        public String requestApproval(String toolName, String rawArguments, String memoryId,
                AgentDeliveryContext.Snapshot origin) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<String> requestOwnerAction(String action, String arguments, String preview,
                AgentDeliveryContext.Snapshot origin) {
            if (refuse) {
                return Optional.empty();
            }
            String id = String.format("%032x", requests.size() + 1);
            requests.add(new Recorded(id, action, arguments, preview));
            return Optional.of(id);
        }

        @Override
        public int pendingCount() {
            return requests.size();
        }
    }
}
