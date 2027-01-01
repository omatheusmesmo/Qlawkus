package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.permission.PermissionAuditEntry;
import dev.omatheusmesmo.qlawkus.permission.PermissionAuditLog;
import dev.omatheusmesmo.qlawkus.permission.PermissionChangeAction;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.permission.PermissionProposalTool;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.permission.PermissionState;
import dev.omatheusmesmo.qlawkus.permission.PermissionStateFile;
import dev.omatheusmesmo.qlawkus.permission.TemporaryGrants;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

/**
 * The whole loosening path with the real approval service: a chat can only ask, and only the owner's
 * decision on the recorded request changes the policy.
 */
class PermissionApprovalFlowTest {

    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot(null, "telegram", "42");
    private static final PermissionService.Actor CHAT = PermissionService.Actor.chat("telegram", "42");
    private static final ToolAccessRegistry REGISTRY = new ToolAccessRegistry(List.of(
            new ToolAccessEntry("deleteEvent", AccessClass.DELETE, AccessSource.INFERRED,
                    "dev.omatheusmesmo.qlawkus.tools.google.calendar.CalendarTool#deleteEvent")));

    @TempDir
    Path root;

    private FileApprovalStore store;
    private PermissionPolicy policy;
    private PermissionService permissions;
    private ApprovalService approvals;
    private CapturingNotifier notifier;
    private AgentDeliveryContext delivery;
    private PermissionProposalTool proposalTool;

    @BeforeEach
    void setUp() {
        store = new FileApprovalStore(root.resolve("approvals"), 100);
        PermissionStateFile file = new PermissionStateFile(root.resolve("permissions"));
        policy = new PermissionPolicy(PermissionState.empty(), List.of(), REGISTRY, file);
        List<OwnerAction> actions = new ArrayList<>();
        notifier = new CapturingNotifier();
        delivery = new AgentDeliveryContext();
        approvals = new ApprovalService(store, new Config(), name -> Optional.empty(), notifier, text -> text,
                Runnable::run, delivery, AgentMeters.disabled(), Clock.systemUTC(), actions, policy);
        permissions = new PermissionService(policy, file,
                new TemporaryGrants(new PermissionAuditLog(root.resolve("permissions"), 50), Clock.systemUTC(),
                        Duration.ofHours(1), policy, conversation -> true),
                approvals, tool -> Optional.empty(), Clock.systemUTC());
        actions.add(new PermissionChangeAction(permissions));
        proposalTool = new PermissionProposalTool(permissions, delivery);
        permissions.set("calendar", "delete", "deny", PermissionService.Actor.admin("admin"), ORIGIN);
    }

    @Test
    void aLooseningAskedFromChatChangesNothingUntilTheOwnerApprovesAndThenAppliesExactlyOnce() {
        PermissionService.Outcome asked = permissions.set("calendar", "delete", "ask", CHAT, ORIGIN);

        assertEquals(PermissionService.Status.PENDING, asked.status());
        assertEquals(PermissionLevel.DENY, policy.levelOf("deleteEvent"));
        ApprovalRequest pending = store.find(asked.requestId()).orElseThrow();
        assertEquals(ApprovalStatus.PENDING, pending.status());
        assertTrue(pending.isOwnerAction());

        ApprovalService.Decision first = approvals.approve(asked.requestId(), "messaging:telegram:42");
        ApprovalService.Decision replay = approvals.approve(asked.requestId(), "messaging:telegram:42");

        assertTrue(first.accepted());
        assertFalse(replay.accepted());
        assertEquals(PermissionLevel.ASK, policy.levelOf("deleteEvent"));
        assertEquals(ApprovalStatus.EXECUTED, store.find(asked.requestId()).orElseThrow().status());
        long applied = permissions.audit().stream().filter(entry -> asked.requestId().equals(entry.requestId())).count();
        assertEquals(1, applied);
    }

    @Test
    void aDeniedLooseningNeverChangesThePolicy() {
        PermissionService.Outcome asked = permissions.set("calendar", "delete", "allow", CHAT, ORIGIN);

        approvals.deny(asked.requestId(), "messaging:telegram:42");

        assertEquals(PermissionLevel.DENY, policy.levelOf("deleteEvent"));
        assertEquals(ApprovalStatus.DENIED, store.find(asked.requestId()).orElseThrow().status());
    }

    @Test
    void theApprovedChangeIsRefusedWhenTheCellMovedSinceItWasAsked() {
        PermissionService.Outcome asked = permissions.set("calendar", "delete", "allow", CHAT, ORIGIN);
        permissions.set("calendar", "delete", "ask", PermissionService.Actor.admin("admin"), ORIGIN);

        approvals.approve(asked.requestId(), "owner");

        assertEquals(PermissionLevel.ASK, policy.levelOf("deleteEvent"));
        assertEquals(ApprovalStatus.FAILED, store.find(asked.requestId()).orElseThrow().status());
    }

    @Test
    void naturalLanguageProposalCreatesPendingPromptAndAppliesOnlyWhenOwnerApproves() {
        delivery.set("conv-telegram-42", "telegram", "42");
        String result = proposalTool.proposePermissionChange("cell", "calendar", "delete", null, "allow", null);

        assertTrue(result.contains("NOT been applied"), result);
        assertEquals(PermissionLevel.DENY, policy.levelOf("deleteEvent"));
        assertEquals(1, notifier.prompts.size());
        ApprovalRequest created = notifier.prompts.get(0);
        assertEquals("telegram", created.providerId());
        assertEquals("42", created.chatId());
        assertTrue(result.contains(created.id()), result);
        assertTrue(created.preview().contains("calendar.delete: deny -> allow"), created.preview());

        ApprovalService.Decision decision = approvals.approve(created.id(), "messaging:telegram:42");
        assertTrue(decision.accepted());
        assertEquals(PermissionLevel.ALLOW, policy.levelOf("deleteEvent"));
        assertEquals(ApprovalStatus.EXECUTED, store.find(created.id()).orElseThrow().status());
        PermissionAuditEntry entry = permissions.audit().stream()
                .filter(item -> created.id().equals(item.requestId()))
                .findFirst()
                .orElseThrow();
        assertEquals("model:conv-telegram-42", entry.actor());
        assertEquals("telegram", entry.channel());
        assertEquals("messaging:telegram:42", entry.approvedBy());
        assertEquals("deny", entry.before());
        assertEquals("allow", entry.after());
    }

    @Test
    void tighteningProposalThroughToolAlsoWaitsForOwnerApprovalAndHandlesStaleOrDenied() {
        delivery.set("conv-discord-9", "discord", "9");
        permissions.set("calendar", "delete", "allow", PermissionService.Actor.admin("admin"), ORIGIN);

        String tightenResult = proposalTool.proposePermissionChange("cell", "calendar", "delete", null, "deny", null);
        ApprovalRequest tightenRequest = notifier.prompts.get(0);
        assertEquals(PermissionLevel.ALLOW, policy.levelOf("deleteEvent"));
        assertTrue(tightenResult.contains(tightenRequest.id()), tightenResult);

        approvals.deny(tightenRequest.id(), "messaging:discord:9");
        assertEquals(PermissionLevel.ALLOW, policy.levelOf("deleteEvent"));
        assertEquals(ApprovalStatus.DENIED, store.find(tightenRequest.id()).orElseThrow().status());

        proposalTool.proposePermissionChange("cell", "calendar", "delete", null, "ask", null);
        ApprovalRequest staleRequest = notifier.prompts.get(1);
        permissions.set("calendar", "delete", "deny", PermissionService.Actor.admin("admin"), ORIGIN);
        approvals.approve(staleRequest.id(), "messaging:discord:9");
        assertEquals(PermissionLevel.DENY, policy.levelOf("deleteEvent"));
        assertEquals(ApprovalStatus.FAILED, store.find(staleRequest.id()).orElseThrow().status());
    }

    private static final class CapturingNotifier implements ApprovalNotifier {
        final List<ApprovalRequest> prompts = new ArrayList<>();

        @Override
        public void notifyOrigin(ApprovalRequest request, String text) {
        }

        @Override
        public void prompt(ApprovalRequest request, MessageCard card) {
            prompts.add(request);
        }

        @Override
        public void decided(ApprovalRequest request) {
        }
    }

    private static final class Config implements ApprovalConfig {
        @Override
        public Optional<List<String>> tools() {
            return Optional.empty();
        }

        @Override
        public Duration expiry() {
            return Duration.ofHours(24);
        }

        @Override
        public int maxPending() {
            return 10;
        }

        @Override
        public int previewMaxChars() {
            return 200;
        }

        @Override
        public boolean holdUnseenAddresses() {
            return true;
        }

        @Override
        public Duration grantDuration() {
            return Duration.ofHours(1);
        }

        @Override
        public Duration grantMax() {
            return Duration.ofHours(8);
        }
    }
}
