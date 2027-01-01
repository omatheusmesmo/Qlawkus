package dev.omatheusmesmo.qlawkus.permission;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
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

/**
 * Where a grant is recorded: its creation, its end and its expiry in the policy audit log, and every call that
 * ran under it in a log of its own, so a run of calls cannot push the owner's policy changes out.
 */
class ApprovalGrantAuditTest {

    private static final String TOOL = "sendEmail";
    private static final String CONVERSATION = "telegram:42";
    private static final String TARGET = "grant:sendEmail in telegram:42";
    private static final String REQUEST_ID = "0123456789abcdef0123456789abcdef";
    private static final Instant START = Instant.parse("2026-11-27T10:00:00Z");
    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot(CONVERSATION, "telegram",
            "42");
    private static final PermissionService.Actor OWNER = PermissionService.Actor.chat("telegram", "42");
    private static final PermissionService.Actor ADMIN = PermissionService.Actor.admin("admin-api:test");
    private static final ToolAccessRegistry REGISTRY = new ToolAccessRegistry(List.of(
            new ToolAccessEntry(TOOL, AccessClass.SEND, AccessSource.INFERRED,
                    "dev.omatheusmesmo.qlawkus.tools.google.gmail.GmailTool#sendEmail")));

    @TempDir
    Path root;

    private MovingClock clock;
    private PermissionPolicy policy;
    private TemporaryGrants grants;
    private PermissionService service;

    @BeforeEach
    void setUp() {
        build();
    }

    private void build() {
        clock = new MovingClock(START);
        PermissionStateFile file = new PermissionStateFile(root.resolve("permissions"));
        policy = new PermissionPolicy(PermissionState.empty(), List.of(), REGISTRY, file);
        grants = new TemporaryGrants(new PermissionAuditLog(root.resolve("permissions"), 3), clock,
                Duration.ofHours(1), policy, conversation -> true);
        service = new PermissionService(policy, file, grants, new RecordingGate(), tool -> Optional.empty(), clock);
    }

    @Test
    void creatingRevokingAndExpiringAGrantAreRecordedInThePolicyLog() {
        service.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);

        PermissionAuditEntry created = service.audit().getFirst();
        assertEquals(START, created.at());
        assertEquals("messaging:telegram:42", created.actor());
        assertEquals("telegram", created.channel());
        assertEquals(TARGET, created.target());
        assertEquals("none", created.before());
        assertEquals("granted", created.after());
        assertEquals(REQUEST_ID, created.requestId());

        String id = service.grants().getFirst().id();
        service.revoke(id, ADMIN);

        PermissionAuditEntry revoked = service.audit().getFirst();
        assertEquals("admin-api:test", revoked.actor());
        assertEquals("rest", revoked.channel());
        assertEquals(TARGET, revoked.target());
        assertEquals("granted", revoked.before());
        assertEquals("revoked", revoked.after());
        assertEquals(REQUEST_ID, revoked.requestId());

        service.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);
        clock.advance(Duration.ofHours(1));
        assertTrue(service.grants().isEmpty());

        PermissionAuditEntry expired = service.audit().getFirst();
        assertEquals(START.plus(Duration.ofHours(1)), expired.at());
        assertEquals("messaging:telegram:42", expired.actor());
        assertEquals("granted", expired.before());
        assertEquals("expired", expired.after());
    }

    @Test
    void everyCallThatRunsUnderAGrantIsRecordedInTheUseLog() {
        service.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);
        assertFalse(grants.covers(TOOL, "telegram:99"));

        assertTrue(grants.covers(TOOL, CONVERSATION));

        assertEquals(1, service.grantUses().size());
        PermissionAuditEntry use = service.grantUses().getFirst();
        assertEquals(START, use.at());
        assertEquals(TARGET, use.target());
        assertEquals("granted", use.before());
        assertEquals("used", use.after());
        assertEquals(REQUEST_ID, use.requestId());
        assertTrue(service.audit().stream().noneMatch(entry -> "used".equals(entry.after())));
    }

    @Test
    void aRunOfUsesNeverPushesThePolicyChangesOutOfTheLog() {
        service.setTool(TOOL, "ask", ADMIN, ORIGIN);
        service.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);

        for (int call = 0; call < 8; call++) {
            assertTrue(grants.covers(TOOL, CONVERSATION));
        }

        assertEquals(3, service.grantUses().size(), "the use log keeps its own retention");
        assertEquals(2, service.audit().size(), "the policy change and the grant are still there");
        assertEquals("granted", service.audit().getFirst().after());
    }

    @Test
    void bothLogsAreReadBackAfterARestart() {
        service.grant(TOOL, CONVERSATION, OWNER, REQUEST_ID);
        assertTrue(grants.covers(TOOL, CONVERSATION));

        build();

        assertEquals(1, service.grantUses().size());
        assertEquals(1, service.audit().size());
        assertTrue(service.grants().isEmpty(), "a restart forgets the grants themselves");
    }

    private static final class RecordingGate implements ApprovalGate {

        @Override
        public String requestApproval(String toolName, String rawArguments, String memoryId,
                AgentDeliveryContext.Snapshot origin) {
            throw new UnsupportedOperationException();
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
