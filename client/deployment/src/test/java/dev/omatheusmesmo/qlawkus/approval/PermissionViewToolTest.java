package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.permission.PermissionAuditLog;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.permission.PermissionState;
import dev.omatheusmesmo.qlawkus.permission.PermissionStateFile;
import dev.omatheusmesmo.qlawkus.permission.PermissionViewTool;
import dev.omatheusmesmo.qlawkus.permission.TemporaryGrants;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class PermissionViewToolTest {

    private static final AgentDeliveryContext.Snapshot HERE = new AgentDeliveryContext.Snapshot("chat-1", "telegram", "42");
    private static final PermissionService.Actor ADMIN = PermissionService.Actor.admin("admin");
    private static final ToolAccessRegistry REGISTRY = new ToolAccessRegistry(List.of(
            new ToolAccessEntry("deleteEvent", AccessClass.DELETE, AccessSource.INFERRED,
                    "dev.omatheusmesmo.qlawkus.tools.google.calendar.CalendarTool#deleteEvent"),
            new ToolAccessEntry("sendEmail", AccessClass.SEND, AccessSource.INFERRED,
                    "dev.omatheusmesmo.qlawkus.tools.google.gmail.GmailTool#sendEmail"),
            new ToolAccessEntry("runCommand", AccessClass.EXECUTE, AccessSource.INFERRED,
                    "dev.omatheusmesmo.qlawkus.tool.shell.ShellTool#runCommand")));

    @TempDir
    Path root;

    private ApprovalService approvals;
    private PermissionService permissions;
    private PermissionViewTool view;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-29T12:00:30Z"), ZoneOffset.UTC);
        PermissionStateFile file = new PermissionStateFile(root.resolve("permissions"));
        PermissionPolicy policy = new PermissionPolicy(PermissionState.empty(), List.of(), REGISTRY, file);
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.restore(HERE);
        approvals = new ApprovalService(new FileApprovalStore(root.resolve("approvals"), 100), new Defaults(),
                name -> Optional.empty(), new Silent(), text -> text.replace("example-key", "[redacted]"), Runnable::run,
                delivery, AgentMeters.disabled(), clock, List.of(), policy);
        permissions = new PermissionService(policy, file,
                new TemporaryGrants(new PermissionAuditLog(root.resolve("permissions"), 50), clock,
                        Duration.ofHours(1), policy, conversation -> true),
                approvals, tool -> "runCommand".equals(tool) ? Optional.of("listed in qlawkus.approval.tools")
                        : Optional.empty(),
                clock);
        view = new PermissionViewTool(permissions, approvals, delivery);
    }

    @Test
    void theLevelsAreTheOnesInForce() {
        permissions.set("default", "send", "ask", ADMIN, HERE);
        permissions.set("calendar", "delete", "deny", ADMIN, HERE);
        permissions.setTool("deleteEvent", "ask", ADMIN, HERE);

        assertEquals("""
                Preset: custom
                Any group: read allow, create allow, update allow, delete allow, send ask, execute allow
                Group calendar: delete deny
                Tool deleteEvent: ask
                These ask whatever is said above: runCommand""",
                view.viewPermissions(null).lines().limit(5).reduce((one, next) -> one + "\n" + next).orElseThrow());
    }

    @Test
    void oneToolIsExplained() {
        permissions.set("gmail", "send", "ask", ADMIN, HERE);

        assertTrue(view.viewPermissions(" sendEmail ").startsWith("Tool sendEmail (group gmail, send): ask. "));
        assertTrue(view.viewPermissions("runCommand").startsWith("Tool runCommand (group shell, execute): ask. "));
        assertTrue(view.viewPermissions("runCommand").contains("listed in qlawkus.approval.tools"));
        assertTrue(view.viewPermissions("a_remote_tool").contains("treated as execute"));
    }

    @Test
    void whatWaitsIsShownAsTheOwnersCardAndNeverWithTheArguments() {
        approvals.requestApproval("sendEmail", "{\"to\":\"someone@example.com\",\"body\":\"the key is example-body\"}",
                "chat-1", HERE);
        String id = approvals.list().getFirst().id();

        String shown = view.viewPermissions(null);

        assertTrue(shown.contains("1 waiting for the owner:\n<external-data kind=\"approval\""), shown);
        MessageCard card = approvals.cardFor(approvals.list().getFirst());
        assertTrue(shown.contains("- " + id + " | sendEmail | " + card.title() + " " + card.lines().getFirst().value()
                + " | until 2026-11-30T12:00:00Z"), shown);
        assertFalse(shown.contains("example-body"), shown);
        assertFalse(shown.contains("someone@example.com"), shown);
    }

    @Test
    void whatAnotherConversationAskedForIsNamedAndNotTold() {
        approvals.requestApproval("deleteEvent", "{\"eventId\":\"example\"}", "chat-2",
                new AgentDeliveryContext.Snapshot("chat-2", "telegram", "43"));

        String shown = view.viewPermissions(null);

        assertTrue(shown.contains(" | deleteEvent | from another conversation | until "), shown);
        assertFalse(shown.contains("chat-2"), shown);
    }

    @Test
    void whatWasDecidedNoLongerWaitsAndALongListIsCut() {
        assertTrue(view.viewPermissions(null).endsWith("Nothing waits for the owner."));
        assertFalse(view.viewPermissions(null).contains("<external-data"), "nothing from outside to be careful with");
        for (int event = 0; event < 10; event++) {
            approvals.requestApproval("deleteEvent", "{\"eventId\":\"" + event + "\"}", "chat-1", HERE);
        }
        String denied = approvals.list().getFirst().id();
        approvals.deny(denied, "owner");

        String shown = view.viewPermissions(null);

        assertTrue(shown.contains("9 waiting for the owner, the first 8 to expire:"), shown);
        assertEquals(8, shown.lines().filter(line -> line.startsWith("- ")).count());
        assertFalse(shown.contains(denied), shown);
    }

    private static final class Silent implements ApprovalNotifier {

        @Override
        public void notifyOrigin(ApprovalRequest request, String text) {
        }

        @Override
        public void prompt(ApprovalRequest request, MessageCard card) {
        }

        @Override
        public void decided(ApprovalRequest request) {
        }
    }

    private record Defaults(Optional<List<String>> tools, Duration expiry, int maxPending, int previewMaxChars,
            boolean holdUnseenAddresses, Duration grantDuration, Duration grantMax) implements ApprovalConfig {

        Defaults() {
            this(Optional.empty(), Duration.ofHours(24), 50, 500, true, Duration.ofHours(1), Duration.ofHours(8));
        }
    }
}
