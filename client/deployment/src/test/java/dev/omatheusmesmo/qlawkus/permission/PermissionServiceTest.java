package dev.omatheusmesmo.qlawkus.permission;

import static dev.omatheusmesmo.qlawkus.permission.PermissionLevel.ALLOW;
import static dev.omatheusmesmo.qlawkus.permission.PermissionLevel.ASK;
import static dev.omatheusmesmo.qlawkus.permission.PermissionLevel.DENY;
import static dev.omatheusmesmo.qlawkus.permission.PermissionService.Status.APPLIED;
import static dev.omatheusmesmo.qlawkus.permission.PermissionService.Status.PENDING;
import static dev.omatheusmesmo.qlawkus.permission.PermissionService.Status.REJECTED;
import static dev.omatheusmesmo.qlawkus.permission.PermissionService.Status.UNCHANGED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.DynamicToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.DynamicToolAccessProvider;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class PermissionServiceTest {

    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot(null, "telegram", "42");
    private static final PermissionService.Actor CHAT = PermissionService.Actor.chat("telegram", "42");
    private static final PermissionService.Actor ADMIN = PermissionService.Actor.admin("admin-api:qlawkus");

    private static final ToolAccessRegistry REGISTRY = new ToolAccessRegistry(List.of(
            entry("deleteEvent", AccessClass.DELETE, "tools.google.calendar.CalendarTool"),
            entry("listEvents", AccessClass.READ, "tools.google.calendar.CalendarTool"),
            entry("trashFile", AccessClass.DELETE, "tools.google.drive.DriveTool"),
            entry("sendEmail", AccessClass.SEND, "tools.google.gmail.GmailTool")));

    private static ToolAccessEntry entry(String tool, AccessClass accessClass, String bean) {
        return new ToolAccessEntry(tool, accessClass, AccessSource.INFERRED,
                "dev.omatheusmesmo.qlawkus." + bean + "#" + tool);
    }

    @TempDir
    Path root;

    private RecordingGate gate;
    private PermissionService service;
    private PermissionPolicy policy;

    @BeforeEach
    void setUp() {
        gate = new RecordingGate();
        build(PermissionState.empty());
    }

    private void build(PermissionState configured) {
        PermissionStateFile file = new PermissionStateFile(root.resolve("permissions"));
        policy = new PermissionPolicy(configured, List.of(), REGISTRY, file);
        Clock clock = Clock.fixed(Instant.parse("2026-11-27T10:00:00Z"), ZoneOffset.UTC);
        service = new PermissionService(policy, file, grants(clock), gate, tool -> Optional.empty(), clock);
    }

    private TemporaryGrants grants(Clock clock) {
        return new TemporaryGrants(new PermissionAuditLog(root.resolve("permissions"), 5), clock, Duration.ofHours(1),
                policy, conversation -> true);
    }

    private PermissionLevel levelOf(String tool) {
        return policy.levelOf(tool);
    }

    @Test
    void tighteningFromChatAppliesAtOnceAndAsksNobody() {
        PermissionService.Outcome outcome = service.set("calendar", "delete", "ask", CHAT, ORIGIN);

        assertEquals(APPLIED, outcome.status());
        assertEquals(ASK, levelOf("deleteEvent"));
        assertTrue(gate.requests.isEmpty());
    }

    @Test
    void everyTighteningStepAppliesFromChat() {
        assertEquals(APPLIED, service.set("calendar", "delete", "deny", CHAT, ORIGIN).status());
        assertEquals(DENY, levelOf("deleteEvent"));

        assertEquals(APPLIED, service.set("drive", "delete", "ask", CHAT, ORIGIN).status());
        assertEquals(APPLIED, service.set("drive", "delete", "deny", CHAT, ORIGIN).status());
        assertEquals(DENY, levelOf("trashFile"));
    }

    @Test
    void cyclingAChatCellUsesItsLiveValueAndStillRequiresApprovalToLoosen() {
        assertEquals(APPLIED, service.cycleCell("calendar", "delete", CHAT, ORIGIN).status());
        assertEquals(ASK, levelOf("deleteEvent"));

        assertEquals(APPLIED, service.cycleCell("calendar", "delete", CHAT, ORIGIN).status());
        assertEquals(DENY, levelOf("deleteEvent"));

        PermissionService.Outcome loosen = service.cycleCell("calendar", "delete", CHAT, ORIGIN);
        assertEquals(PENDING, loosen.status());
        assertEquals(DENY, levelOf("deleteEvent"));
    }

    @Test
    void looseningFromChatIsNotAppliedAndWaitsForTheOwner() {
        service.set("calendar", "delete", "deny", CHAT, ORIGIN);

        PermissionService.Outcome outcome = service.set("calendar", "delete", "ask", CHAT, ORIGIN);

        assertEquals(PENDING, outcome.status());
        assertNotNull(outcome.requestId());
        assertEquals(DENY, levelOf("deleteEvent"), "nothing changes until the owner approves");
        assertEquals(1, gate.requests.size());
        assertTrue(gate.requests.get(0).preview().contains("deny -> ask"), gate.requests.get(0).preview());
        assertTrue(gate.requests.get(0).arguments().contains("\"from\":\"deny\""));
    }

    @Test
    void denyToAllowFromChatWaitsForTheOwner() {
        service.set("calendar", "delete", "deny", CHAT, ORIGIN);

        assertEquals(PENDING, service.set("calendar", "delete", "allow", CHAT, ORIGIN).status());
        assertEquals(DENY, levelOf("deleteEvent"));
    }

    @Test
    void askToAllowFromChatWaitsForTheOwner() {
        build(PermissionState.empty().withCell("calendar", AccessClass.DELETE, ASK));

        assertEquals(PENDING, service.set("calendar", "delete", "allow", CHAT, ORIGIN).status());
        assertEquals(ASK, levelOf("deleteEvent"));
    }

    @Test
    void anAdminMayLoosenDirectly() {
        service.set("calendar", "delete", "deny", ADMIN, ORIGIN);

        PermissionService.Outcome outcome = service.set("calendar", "delete", "allow", ADMIN, ORIGIN);

        assertEquals(APPLIED, outcome.status());
        assertEquals(ALLOW, levelOf("deleteEvent"));
        assertTrue(gate.requests.isEmpty());
    }

    @Test
    void settingTheLevelAlreadyInForceChangesNothing() {
        PermissionService.Outcome outcome = service.set("calendar", "delete", "allow", CHAT, ORIGIN);

        assertEquals(UNCHANGED, outcome.status());
        assertTrue(service.audit().isEmpty());
    }

    @Test
    void theApprovedLooseningAppliesOnceAndIsAudited() {
        service.set("calendar", "delete", "deny", CHAT, ORIGIN);
        service.set("calendar", "delete", "ask", CHAT, ORIGIN);
        ApprovalRequest request = gate.requestAsApproved("owner:telegram:42", "abc");

        String summary = service.applyApproved(request);

        assertEquals(ASK, levelOf("deleteEvent"));
        assertTrue(summary.contains("calendar") && summary.contains("ask"), summary);
        PermissionAuditEntry entry = service.audit().get(0);
        assertEquals("messaging:telegram:42", entry.actor());
        assertEquals("telegram", entry.channel());
        assertEquals("owner:telegram:42", entry.approvedBy());
        assertEquals("deny", entry.before());
        assertEquals("ask", entry.after());
        assertEquals("abc", entry.requestId());
    }

    @Test
    void anApprovedLooseningIsRefusedWhenTheCellChangedSinceItWasAsked() {
        service.set("calendar", "delete", "deny", CHAT, ORIGIN);
        service.set("calendar", "delete", "allow", CHAT, ORIGIN);
        ApprovalRequest request = gate.requestAsApproved("owner", "id1");
        service.set("calendar", "delete", "ask", ADMIN, ORIGIN);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> service.applyApproved(request));

        assertTrue(refused.getMessage().contains("changed"), refused.getMessage());
        assertEquals(ASK, levelOf("deleteEvent"));
    }

    @Test
    void presetThatOnlyTightensAppliesFromChat() {
        PermissionService.Outcome outcome = service.applyPreset("readonly", CHAT, ORIGIN);

        assertEquals(APPLIED, outcome.status());
        assertEquals(ALLOW, levelOf("listEvents"));
        assertEquals(DENY, levelOf("deleteEvent"));
        assertEquals(DENY, levelOf("sendEmail"));
    }

    @Test
    void presetThatLoosensAnythingWaitsForTheOwnerWhenItComesFromChat() {
        service.applyPreset("readonly", ADMIN, ORIGIN);

        PermissionService.Outcome outcome = service.applyPreset("trusted", CHAT, ORIGIN);

        assertEquals(PENDING, outcome.status());
        assertEquals(DENY, levelOf("deleteEvent"));
        assertEquals(1, gate.requests.size());
    }

    @Test
    void anApprovedPresetIsRefusedWhenThePolicyMovedOnSinceItWasAsked() {
        service.applyPreset("readonly", ADMIN, ORIGIN);
        service.applyPreset("trusted", CHAT, ORIGIN);
        ApprovalRequest request = gate.requestAsApproved("owner", "id2");
        service.set("drive", "delete", "ask", ADMIN, ORIGIN);

        assertThrows(IllegalStateException.class,
                () -> service.applyApproved(request));

        assertEquals(DENY, levelOf("deleteEvent"));
    }

    @Test
    void anAdminAppliesAnyPresetDirectlyAndAnUnknownOneIsRejected() {
        assertEquals(APPLIED, service.applyPreset("trusted", ADMIN, ORIGIN).status());
        assertEquals(REJECTED, service.applyPreset("paranoid", ADMIN, ORIGIN).status());
    }

    @Test
    void resetFromChatWaitsWhenItWouldLoosenAndAnAdminAppliesIt() {
        service.set("calendar", "delete", "deny", ADMIN, ORIGIN);

        assertEquals(PENDING, service.reset(CHAT, ORIGIN).status());
        assertEquals(DENY, levelOf("deleteEvent"));

        assertEquals(APPLIED, service.reset(ADMIN, ORIGIN).status());
        assertEquals(ALLOW, levelOf("deleteEvent"));
    }

    @Test
    void aToolExceptionFollowsTheSameAsymmetry() {
        assertEquals(APPLIED, service.setTool("deleteEvent", "deny", CHAT, ORIGIN).status());
        assertEquals(DENY, levelOf("deleteEvent"));
        assertEquals(ALLOW, levelOf("trashFile"));

        assertEquals(PENDING, service.setTool("deleteEvent", "allow", CHAT, ORIGIN).status());
        assertEquals(DENY, levelOf("deleteEvent"));
    }

    @Test
    void resetFromChatWaitsWhenItDropsTheOnlyExceptionOfAToolTheBuildDidNotClassify() {
        assertEquals(APPLIED, service.setTool("remote_search", "deny", ADMIN, ORIGIN).status());
        assertEquals(DENY, levelOf("remote_search"));

        assertEquals(PENDING, service.reset(CHAT, ORIGIN).status());
        assertEquals(DENY, levelOf("remote_search"));
    }

    @Test
    void theOperationDefaultRowIsSetThroughTheDefaultGroup() {
        assertEquals(APPLIED, service.set("default", "send", "ask", CHAT, ORIGIN).status());

        assertEquals(ASK, levelOf("sendEmail"));
    }

    @Test
    void anUnknownGroupOperationOrLevelIsRejectedAndRecordsNothing() {
        assertEquals(REJECTED, service.set("calender", "delete", "ask", CHAT, ORIGIN).status());
        assertEquals(REJECTED, service.set("calendar", "remove", "ask", CHAT, ORIGIN).status());
        assertEquals(REJECTED, service.set("calendar", "delete", "maybe", CHAT, ORIGIN).status());
        assertEquals(REJECTED, service.setTool("bad name!", "ask", CHAT, ORIGIN).status());

        assertEquals(ALLOW, levelOf("deleteEvent"));
        assertTrue(service.audit().isEmpty());
    }

    @Test
    void whenTheApprovalQueueIsFullTheLooseningIsRefusedNotApplied() {
        service.set("calendar", "delete", "deny", CHAT, ORIGIN);
        gate.refuse = true;

        PermissionService.Outcome outcome = service.set("calendar", "delete", "allow", CHAT, ORIGIN);

        assertEquals(REJECTED, outcome.status());
        assertEquals(DENY, levelOf("deleteEvent"));
    }

    @Test
    void changesSurviveARestart() {
        service.set("calendar", "delete", "deny", ADMIN, ORIGIN);
        service.setTool("sendEmail", "ask", ADMIN, ORIGIN);

        build(PermissionState.empty());

        assertEquals(DENY, levelOf("deleteEvent"));
        assertEquals(ASK, levelOf("sendEmail"));
        assertEquals(2, service.audit().size(), "the audit log survives too");
    }

    @Test
    void theAuditLogRecordsWhoWhenWhereAndBeforeAndAfterNewestFirst() {
        service.set("calendar", "delete", "ask", CHAT, ORIGIN);
        service.set("calendar", "delete", "deny", ADMIN, ORIGIN);

        List<PermissionAuditEntry> audit = service.audit();

        assertEquals(2, audit.size());
        PermissionAuditEntry latest = audit.get(0);
        assertEquals("admin-api:qlawkus", latest.actor());
        assertEquals("rest", latest.channel());
        assertEquals("calendar.delete", latest.target());
        assertEquals("ask", latest.before());
        assertEquals("deny", latest.after());
        assertEquals(Instant.parse("2026-11-27T10:00:00Z"), latest.at());
        assertEquals("messaging:telegram:42", audit.get(1).actor());
    }

    @Test
    void theAuditLogIsBounded() {
        for (int i = 0; i < 8; i++) {
            service.set("calendar", "delete", i % 2 == 0 ? "ask" : "allow", ADMIN, ORIGIN);
        }

        assertEquals(5, service.audit().size());
    }

    @Test
    void explainNamesTheCellThatDecidedAndTheApprovalListThatAddsAsk() {
        service.set("calendar", "delete", "deny", ADMIN, ORIGIN);
        PermissionService withLegacy = new PermissionService(policy,
                new PermissionStateFile(root.resolve("permissions")), grants(Clock.systemUTC()), gate,
                tool -> tool.equals("sendEmail") ? Optional.of("listed in qlawkus.approval.tools") : Optional.empty(),
                Clock.systemUTC());

        PermissionService.Explanation denied = withLegacy.explain("deleteEvent");
        PermissionService.Explanation forced = withLegacy.explain("sendEmail");

        assertEquals(DENY, denied.level());
        assertEquals("calendar", denied.group());
        assertEquals(AccessClass.DELETE, denied.accessClass());
        assertTrue(denied.reasons().get(0).contains("calendar delete"), denied.reasons().toString());
        assertEquals(ASK, forced.level());
        assertTrue(forced.reasons().stream().anyMatch(reason -> reason.contains("qlawkus.approval.tools")));
    }

    @Test
    void explainOfAnUnknownToolSaysItIsTreatedAsExecute() {
        PermissionService.Explanation explanation = service.explain("mysteryTool");

        assertEquals(AccessClass.EXECUTE, explanation.accessClass());
        assertEquals("external", explanation.group());
        assertFalse(explanation.reasons().isEmpty());
    }

    @Test
    void modelActorNeverMayLoosenAndFormatsConversationAndChannel() {
        PermissionService.Actor model = PermissionService.Actor.model("conv-42", "telegram");

        assertEquals("model:conv-42", model.name());
        assertEquals("telegram", model.channel());
        assertFalse(model.mayLoosen());

        PermissionService.Actor fallback = PermissionService.Actor.model(null, " ");
        assertEquals("model:unknown", fallback.name());
        assertEquals("agent", fallback.channel());
        assertFalse(fallback.mayLoosen());
    }

    @Test
    void proposeCellNeverAppliesTighteningOrLooseningDirectly() {
        PermissionService.Actor model = PermissionService.Actor.model("conv-1", "telegram");

        PermissionService.Outcome tighten = service.proposeCell("calendar", "delete", "ask", model, ORIGIN);
        assertEquals(PENDING, tighten.status());
        assertNotNull(tighten.requestId());
        assertEquals(ALLOW, levelOf("deleteEvent"));
        assertFalse(Files.exists(root.resolve("permissions").resolve("state.json")));

        PermissionService.Outcome adminProposed = service.proposeCell("calendar", "delete", "deny", ADMIN, ORIGIN);
        assertEquals(PENDING, adminProposed.status());
        assertEquals(ALLOW, levelOf("deleteEvent"));

        service.set("calendar", "delete", "deny", ADMIN, ORIGIN);
        PermissionService.Outcome loosen = service.proposeCell("calendar", "delete", "allow", model, ORIGIN);
        assertEquals(PENDING, loosen.status());
        assertEquals(DENY, levelOf("deleteEvent"));
        assertEquals(3, gate.requests.size());
        assertEquals("Permission change: calendar.delete: allow -> ask", gate.requests.get(0).preview());
        assertTrue(gate.requests.get(2).arguments().contains("\"actor\":\"model:conv-1\""));
    }

    @Test
    void proposeToolPresetAndResetAlwaysQueueWhenValidAndChanged() {
        PermissionService.Actor model = PermissionService.Actor.model("conv-2", "discord");

        assertEquals(PENDING, service.proposeTool("deleteEvent", "deny", model, ORIGIN).status());
        assertEquals(ALLOW, levelOf("deleteEvent"));

        assertEquals(PENDING, service.proposePreset("readonly", model, ORIGIN).status());
        assertEquals(ALLOW, levelOf("deleteEvent"));

        assertEquals(UNCHANGED, service.proposeReset(model, ORIGIN).status());

        service.set("calendar", "delete", "deny", ADMIN, ORIGIN);
        assertEquals(PENDING, service.proposeReset(model, ORIGIN).status());
        assertEquals(DENY, levelOf("deleteEvent"));
    }

    @Test
    void proposeRejectsInvalidInputsUnchangedAndFullQueueWithoutMutatingPolicy() {
        PermissionService.Actor model = PermissionService.Actor.model("conv-3", "telegram");

        assertEquals(UNCHANGED, service.proposeCell("calendar", "delete", "allow", model, ORIGIN).status());
        assertEquals(UNCHANGED, service.proposeTool("deleteEvent", "allow", model, ORIGIN).status());
        assertEquals(REJECTED, service.proposeCell("calender", "delete", "ask", model, ORIGIN).status());
        assertEquals(REJECTED, service.proposeCell("calendar", "remove", "ask", model, ORIGIN).status());
        assertEquals(REJECTED, service.proposeCell("calendar", "delete", "maybe", model, ORIGIN).status());
        assertEquals(REJECTED, service.proposeTool("bad name!", "ask", model, ORIGIN).status());
        assertEquals(REJECTED, service.proposePreset("paranoid", model, ORIGIN).status());
        assertTrue(gate.requests.isEmpty());

        gate.refuse = true;
        assertEquals(REJECTED, service.proposeCell("calendar", "delete", "ask", model, ORIGIN).status());
        assertEquals(ALLOW, levelOf("deleteEvent"));
    }

    @Test
    void explainReportsDynamicClassificationSourceAndUpdatesWhenDisconnected() {
        AtomicReference<Optional<DynamicToolAccess>> live = new AtomicReference<>(
                Optional.of(new DynamicToolAccess(AccessClass.READ, "MCP hint readOnlyHint=true")));
        PermissionStateFile file = new PermissionStateFile(root.resolve("dynamic-permissions"));
        PermissionPolicy dynamicPolicy = new PermissionPolicy(
                PermissionState.empty().withDefault(AccessClass.DELETE, DENY),
                List.of(), REGISTRY,
                List.<DynamicToolAccessProvider> of(tool -> "mcp_docs_search".equals(tool) ? live.get() : Optional.empty()),
                file);
        PermissionService dynamicService = new PermissionService(dynamicPolicy, file,
                new TemporaryGrants(new PermissionAuditLog(root.resolve("dynamic-permissions"), 5), Clock.systemUTC(),
                        Duration.ofHours(1), dynamicPolicy, conversation -> true),
                gate, tool -> Optional.empty(), Clock.systemUTC());

        PermissionService.Explanation readExplain = dynamicService.explain("mcp_docs_search");
        assertEquals(AccessClass.READ, readExplain.accessClass());
        assertEquals("external", readExplain.group());
        assertEquals(ALLOW, readExplain.level());
        assertTrue(readExplain.reasons().stream().anyMatch(r -> r.contains("MCP hint readOnlyHint=true")),
                readExplain.reasons().toString());
        assertTrue(readExplain.reasons().stream().noneMatch(r -> r.contains("No build-time class is known")),
                readExplain.reasons().toString());

        live.set(Optional.of(new DynamicToolAccess(AccessClass.DELETE, "MCP hint destructiveHint=true")));
        PermissionService.Explanation deleteExplain = dynamicService.explain("mcp_docs_search");
        assertEquals(AccessClass.DELETE, deleteExplain.accessClass());
        assertEquals(DENY, deleteExplain.level());
        assertTrue(deleteExplain.reasons().stream().anyMatch(r -> r.contains("MCP hint destructiveHint=true")),
                deleteExplain.reasons().toString());

        live.set(Optional.empty());
        PermissionService.Explanation disconnected = dynamicService.explain("mcp_docs_search");
        assertEquals(AccessClass.EXECUTE, disconnected.accessClass());
        assertTrue(disconnected.reasons().stream().anyMatch(r -> r.contains("No build-time class is known")),
                disconnected.reasons().toString());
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
        public int pendingCount() {
            return requests.size();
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

        ApprovalRequest requestAsApproved(String approver, String id) {
            Recorded last = requests.get(requests.size() - 1);
            Instant now = Instant.parse("2026-11-27T10:00:00Z");
            return new ApprovalRequest(id, last.action(), last.arguments(), "hash", last.preview(), null,
                    "telegram", "42", ApprovalStatus.EXECUTING, now, now.plusSeconds(60),
                    now, approver, null);
        }
    }
}
