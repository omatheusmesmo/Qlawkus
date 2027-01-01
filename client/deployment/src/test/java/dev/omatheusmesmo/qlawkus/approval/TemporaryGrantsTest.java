package dev.omatheusmesmo.qlawkus.approval;

import static dev.omatheusmesmo.qlawkus.permission.PermissionService.Status.APPLIED;
import static dev.omatheusmesmo.qlawkus.permission.PermissionService.Status.REJECTED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.permission.PermissionAuditLog;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.permission.PermissionState;
import dev.omatheusmesmo.qlawkus.permission.PermissionStateFile;
import dev.omatheusmesmo.qlawkus.permission.TemporaryGrants;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

/**
 * What a temporary grant covers and what it never covers, through the same executor the model's calls go to.
 */
class TemporaryGrantsTest {

    private static final String TOOL = "sendEmail";
    private static final String OTHER_TOOL = "deleteEvent";
    private static final String CONVERSATION = "telegram:42";
    private static final String REQUEST_ID = "0123456789abcdef0123456789abcdef";
    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot(CONVERSATION, "telegram",
            "42");
    private static final PermissionService.Actor OWNER = PermissionService.Actor.chat("telegram", "42");
    private static final PermissionService.Actor ADMIN = PermissionService.Actor.admin("admin-api:test");
    private static final ToolAccessRegistry REGISTRY = new ToolAccessRegistry(List.of(
            entry(TOOL, AccessClass.SEND), entry(OTHER_TOOL, AccessClass.DELETE)));

    @TempDir
    Path root;

    private final List<ApprovalRequirement> requirements = new ArrayList<>();
    private Optional<List<String>> listed = Optional.empty();
    private boolean askedByTheOwner = true;
    private MovingClock clock;
    private PermissionPolicy policy;
    private TemporaryGrants grants;
    private PermissionService permissions;
    private RecordingGate gate;
    private CountingExecutor delegate;

    @BeforeEach
    void setUp() {
        clock = new MovingClock(Instant.parse("2026-11-27T10:00:00Z"));
        gate = new RecordingGate();
        delegate = new CountingExecutor();
        build(Duration.ofHours(1));
    }

    private void build(Duration grantFor) {
        PermissionStateFile file = new PermissionStateFile(root.resolve("permissions"));
        policy = new PermissionPolicy(PermissionState.empty(), List.of(), REGISTRY, file);
        grants = new TemporaryGrants(new PermissionAuditLog(root.resolve("permissions"), 50), clock, grantFor, policy,
                conversation -> askedByTheOwner);
        permissions = new PermissionService(policy, file, grants, gate, tool -> Optional.empty(), clock);
    }

    @Test
    void aGrantLetsLaterCallsOfThatToolInThatConversationRunWithoutACard() {
        ask(TOOL);
        assertEquals("held", call(TOOL, CONVERSATION));

        assertEquals(APPLIED, permissions.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID).status());

        assertEquals("ran", call(TOOL, CONVERSATION));
        assertEquals(1, delegate.calls);
        assertEquals(1, gate.calls);
    }

    @Test
    void aGrantedCallIsNotMarkedAsAnApprovedExecution() {
        ask(TOOL);
        permissions.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);

        call(TOOL, CONVERSATION);

        assertEquals(List.of(false), delegate.approved);
    }

    @Test
    void anExpiredGrantAsksAgain() {
        ask(TOOL);
        permissions.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);
        clock.advance(Duration.ofMinutes(59));
        assertEquals("ran", call(TOOL, CONVERSATION));

        clock.advance(Duration.ofMinutes(2));

        assertEquals("held", call(TOOL, CONVERSATION));
        assertEquals(1, delegate.calls);
        assertTrue(permissions.grants().isEmpty());
    }

    @Test
    void aRevokedGrantAsksAgain() {
        ask(TOOL);
        permissions.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);
        assertEquals("ran", call(TOOL, CONVERSATION));
        String id = permissions.grants().getFirst().id();

        assertEquals(APPLIED, permissions.revoke(id, OWNER).status());

        assertEquals("held", call(TOOL, CONVERSATION));
        assertEquals(1, delegate.calls);
        assertEquals(REJECTED, permissions.revoke(id, OWNER).status());
    }

    @Test
    void anotherConversationOrAnotherToolStillAsks() {
        ask(TOOL);
        ask(OTHER_TOOL);
        permissions.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);

        assertEquals("held", call(TOOL, "telegram:99"));
        assertEquals("held", call(OTHER_TOOL, CONVERSATION));
        assertEquals(0, delegate.calls);
    }

    @Test
    void denyWinsOverAGrant() {
        listed = Optional.of(List.of(TOOL));
        permissions.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);
        assertEquals("ran", call(TOOL, CONVERSATION));

        permissions.setTool(TOOL, "deny", ADMIN, ORIGIN);

        assertEquals("held", call(TOOL, CONVERSATION));
        assertEquals(REJECTED, permissions.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID).status());
        assertEquals(1, delegate.calls);
    }

    @Test
    void someoneElseInTheChatCannotUseTheGrantOfTheOwner() {
        ask(TOOL);
        permissions.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);
        askedByTheOwner = false;

        assertEquals("held", call(TOOL, CONVERSATION));
        assertEquals(0, delegate.calls);
        assertTrue(permissions.grantUses().isEmpty());

        askedByTheOwner = true;
        assertEquals("ran", call(TOOL, CONVERSATION));
    }

    @Test
    void aChangeOfThePolicyEndsEveryGrant() {
        ask(TOOL);
        permissions.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);

        ask(OTHER_TOOL);

        assertTrue(permissions.grants().isEmpty());
        assertEquals("held", call(TOOL, CONVERSATION));
        assertTrue(permissions.audit().stream().anyMatch(entry -> "ended".equals(entry.after())));
    }

    @Test
    void theCardOffersAGrantOnlyForACallThatNothingButARuleOfTheOwnerHolds() {
        ask(TOOL);

        call(TOOL, CONVERSATION);
        executor(TOOL, (tool, arguments, memoryId) -> true).execute(request(TOOL), CONVERSATION);

        assertEquals(List.of(true, false), gate.grantable);
    }

    @Test
    void aGuardHoldStillAsksWithAGrantInForce() {
        ask(TOOL);
        permissions.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);
        requirements.add(tool -> TOOL.equals(tool));

        assertEquals("held", call(TOOL, CONVERSATION));
        assertEquals(0, delegate.calls);
    }

    @Test
    void aCallAholdHoldsStillAsksWithAGrantInForce() {
        ask(TOOL);
        permissions.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);
        ApprovalToolExecutor.CallHold hold = (tool, arguments, memoryId) -> true;

        String result = executor(TOOL, hold).execute(request(TOOL), CONVERSATION);

        assertEquals("held", result);
        assertEquals(0, delegate.calls);
    }

    @Test
    void aModelTurnOrAnImportedArchiveCannotCreateOrExtendAGrant() {
        ask(TOOL);

        assertEquals(REJECTED, permissions.grant(TOOL, CONVERSATION,
                PermissionService.Actor.model(CONVERSATION, "telegram"), REQUEST_ID).status());
        assertEquals(REJECTED, permissions.grant(TOOL, CONVERSATION, PermissionService.Actor.archive(), REQUEST_ID)
                .status());
        assertEquals(REJECTED, permissions.revoke("any", PermissionService.Actor.model(CONVERSATION, "telegram"))
                .status());

        assertTrue(permissions.grants().isEmpty());
        assertEquals("held", call(TOOL, CONVERSATION));
    }

    @Test
    void aGrantNeedsAConversationSomebodyWatchesAndAToolThatIsNotAnOwnerAction() {
        ask(TOOL);

        assertEquals(REJECTED, permissions.grant(TOOL, ConversationId.HEARTBEAT, OWNER, REQUEST_ID).status());
        assertEquals(REJECTED,
                permissions.grant(TOOL, ConversationId.crew("0123456789abcdef", "research"), OWNER, REQUEST_ID)
                        .status());
        assertEquals(REJECTED, permissions.grant(TOOL, " ", OWNER, REQUEST_ID).status());
        assertEquals(REJECTED, permissions.grant(TOOL, null, OWNER, REQUEST_ID).status());
        assertEquals(REJECTED,
                permissions.grant(OwnerAction.PREFIX + "permissions", CONVERSATION, OWNER, REQUEST_ID).status());

        assertTrue(permissions.grants().isEmpty());
    }

    @Test
    void aGrantEndsWithItsConversation() {
        ask(TOOL);
        permissions.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);
        permissions.endConversation("telegram:99");
        assertEquals("ran", call(TOOL, CONVERSATION));

        permissions.endConversation(CONVERSATION);

        assertEquals("held", call(TOOL, CONVERSATION));
        assertEquals(1, delegate.calls);
    }

    @Test
    void withTheDurationAtZeroNoGrantIsMade() {
        build(Duration.ZERO);
        ask(TOOL);

        assertEquals(REJECTED, permissions.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID).status());

        assertEquals("held", call(TOOL, CONVERSATION));
    }

    private void ask(String tool) {
        assertEquals(APPLIED, permissions.setTool(tool, "ask", ADMIN, ORIGIN).status());
    }

    private String call(String tool, String conversation) {
        return executor(tool, ApprovalToolExecutor.CallHold.NONE).execute(request(tool), conversation);
    }

    private ApprovalToolExecutor executor(String tool, ApprovalToolExecutor.CallHold hold) {
        ApprovalPolicy rules = new ApprovalPolicy(new Config(listed), requirements, policy);
        return new ApprovalToolExecutor(tool, delegate, rules::waitFor, hold, grants, gate, new AgentDeliveryContext());
    }

    private static ToolExecutionRequest request(String name) {
        return ToolExecutionRequest.builder().id("call-1").name(name).arguments("{\"to\":\"ana@example.com\"}")
                .build();
    }

    private static ToolAccessEntry entry(String tool, AccessClass accessClass) {
        return new ToolAccessEntry(tool, accessClass, AccessSource.INFERRED,
                "dev.omatheusmesmo.qlawkus.tools.google.gmail.GmailTool#" + tool);
    }

    private record Config(Optional<List<String>> tools) implements ApprovalConfig {

        @Override
        public Duration expiry() {
            return Duration.ofHours(24);
        }

        @Override
        public int maxPending() {
            return 50;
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

    private static final class CountingExecutor implements ToolExecutor {

        int calls;
        final List<Boolean> approved = new ArrayList<>();

        @Override
        public String execute(ToolExecutionRequest request, Object memoryId) {
            calls++;
            approved.add(ApprovedExecution.active());
            return "ran";
        }

        @Override
        public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
            return ToolExecutionResult.builder().resultText(execute(request, context.chatMemoryId())).build();
        }
    }

    private static final class RecordingGate implements ApprovalGate {

        int calls;
        final List<Boolean> grantable = new ArrayList<>();

        @Override
        public String requestApproval(String toolName, String rawArguments, String memoryId,
                AgentDeliveryContext.Snapshot origin) {
            calls++;
            return "held";
        }

        @Override
        public String requestApproval(String toolName, String rawArguments, String memoryId,
                AgentDeliveryContext.Snapshot origin, boolean grantable) {
            this.grantable.add(grantable);
            return requestApproval(toolName, rawArguments, memoryId, origin);
        }

        @Override
        public Optional<String> requestOwnerAction(String action, String arguments, String preview,
                AgentDeliveryContext.Snapshot origin) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int pendingCount() {
            return 0;
        }
    }

    private static final class MovingClock extends Clock {

        private Instant now;

        MovingClock(Instant start) {
            this.now = start;
        }

        void advance(Duration by) {
            now = now.plus(by);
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
            return now;
        }
    }
}
