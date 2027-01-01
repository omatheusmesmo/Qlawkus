package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.ToolPermissions;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class ApprovalPolicyTest {

    private static final ToolPermissions ALLOW_ALL = tool -> PermissionLevel.ALLOW;

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final AgentMeters meters = new AgentMeters(registry);

    @AfterEach
    void clearHolds() {
        UnattendedHolds.clear();
    }

    @Test
    void withNothingConfiguredNoToolWaitsForTheOwner() {
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.empty()), List.of(), ALLOW_ALL);

        assertFalse(policy.requires("sendEmail"));
    }

    @Test
    void aToolNamedInTheConfigurationWaitsForTheOwner() {
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.of(List.of("sendEmail"))), List.of(), ALLOW_ALL);

        assertTrue(policy.requires("sendEmail"));
        assertFalse(policy.requires("readFile"));
    }

    @Test
    void aToolAnExtensionAsksForWaitsForTheOwnerEvenWhenTheConfigurationIsEmpty() {
        ApprovalRequirement fromExtension = name -> name.equals("installSkill");
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.empty()), List.of(fromExtension), ALLOW_ALL);

        assertTrue(policy.requires("installSkill"));
        assertFalse(policy.requires("searchSkillHub"));
    }

    @Test
    void oneRequirementSayingNoNeverLiftsAnotherSourcesYes() {
        ApprovalRequirement declines = name -> false;
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.of(List.of("sendEmail"))), List.of(declines), ALLOW_ALL);

        assertTrue(policy.requires("sendEmail"));
    }

    @Test
    void aToolTheMatrixSaysAskForWaitsForTheOwner() {
        ToolPermissions matrix = tool -> tool.equals("deleteEvent") ? PermissionLevel.ASK : PermissionLevel.ALLOW;
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.empty()), List.of(), matrix);

        assertTrue(policy.requires("deleteEvent"));
        assertFalse(policy.requires("listEvents"));
    }

    @Test
    void theMatrixSayingAllowNeverLiftsAToolTheApprovalListNamed() {
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.of(List.of("sendEmail"))), List.of(), ALLOW_ALL);

        assertTrue(policy.requires("sendEmail"));
    }

    @Test
    void theMatrixSayingAllowNeverLiftsAnExtensionRequirement() {
        ApprovalRequirement fromExtension = name -> name.equals("installSkill");
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.empty()), List.of(fromExtension), ALLOW_ALL);

        assertTrue(policy.requires("installSkill"));
    }

    @Test
    void theReasonNamesTheListOrTheExtensionThatAddsAsk() {
        ApprovalRequirement fromExtension = name -> name.equals("installSkill");
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.of(List.of("sendEmail"))),
                List.of(fromExtension), ALLOW_ALL);

        assertTrue(policy.reasonFor("sendEmail").orElseThrow().contains("qlawkus.approval.tools"));
        assertTrue(policy.reasonFor("installSkill").orElseThrow().contains("extension"));
        assertTrue(policy.reasonFor("readFile").isEmpty());
    }

    @Test
    void aFloorHoldIsCountedEvenWhenTheMatrixAlreadyAsksForTheSameCall() {
        ToolPermissions matrix = tool -> PermissionLevel.ASK;
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.empty()), List.of(floorFor("deleteFile")), matrix);

        assertTrue(policy.requires("deleteFile"));
        assertEquals(1.0, holds("heartbeat", "floor"));
        assertEquals(Optional.of(new UnattendedHolds.Hold("heartbeat", "floor")), UnattendedHolds.take());
    }

    @Test
    void aCallNoRequirementHoldsIsNotCountedEvenWhenTheMatrixAsks() {
        ToolPermissions matrix = tool -> PermissionLevel.ASK;
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.empty()), List.of(floorFor("deleteFile")), matrix);

        assertTrue(policy.requires("listEvents"));
        assertEquals(0.0, holds("heartbeat", "floor"));
        assertEquals(Optional.empty(), UnattendedHolds.take());
    }

    @Test
    void aHeldCallDoesNotLeaveItsHoldBehindForTheNextDecision() {
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.empty()), List.of(floorFor("deleteFile")),
                ALLOW_ALL);

        assertTrue(policy.requires("deleteFile"));
        assertFalse(policy.requires("listEvents"));
        assertEquals(Optional.empty(), UnattendedHolds.take());
    }

    @Test
    void aToolNamedInTheConfigurationIsStillCheckedByTheRequirementsSoItsHoldIsCounted() {
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.of(List.of("deleteFile"))),
                List.of(floorFor("deleteFile")), ALLOW_ALL);

        assertEquals(Optional.of("listed in qlawkus.approval.tools"), policy.reasonFor("deleteFile"));
        assertEquals(1.0, holds("heartbeat", "floor"));
    }

    private ApprovalRequirement floorFor(String tool) {
        return name -> {
            if (!tool.equals(name)) {
                return false;
            }
            UnattendedHolds.record(meters, ConversationId.HEARTBEAT, AgentMeters.UNATTENDED_REASON_FLOOR);
            return true;
        };
    }

    private double holds(String source, String reason) {
        Counter counter = registry.find(AgentMeters.APPROVAL_UNATTENDED)
                .tags("source", source, "reason", reason).counter();
        return counter == null ? 0.0 : counter.count();
    }

    @Test
    void startJobWaitsForTheOwnerWhenRunCommandIsInTheApprovalList() {
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.of(List.of("runCommand"))), List.of(), ALLOW_ALL);

        assertTrue(policy.requires("startJob"));
        assertEquals("listed in qlawkus.approval.tools", policy.reasonFor("startJob").orElseThrow());
        assertFalse(policy.requires("jobStatus"));
    }

    @Test
    void startJobWaitsWhenAnExtensionRequiresRunCommand() {
        ApprovalRequirement requirement = name -> name.equals("runCommand");
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.empty()), List.of(requirement), ALLOW_ALL);

        assertTrue(policy.requires("startJob"));
    }

    @Test
    void theWaitSaysWhetherAnOwnerRuleOrAGuardHoldsTheTool() {
        ApprovalRequirement fromExtension = name -> name.equals("installSkill");
        ToolPermissions matrix = tool -> tool.equals("deleteEvent") ? PermissionLevel.ASK : PermissionLevel.ALLOW;
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.of(List.of("sendEmail"))), List.of(fromExtension),
                matrix);

        assertEquals(ApprovalPolicy.Wait.NONE, policy.waitFor("readFile"));
        assertEquals(ApprovalPolicy.Wait.OWNER_RULE, policy.waitFor("sendEmail"));
        assertEquals(ApprovalPolicy.Wait.OWNER_RULE, policy.waitFor("deleteEvent"));
        assertEquals(ApprovalPolicy.Wait.GUARD, policy.waitFor("installSkill"));
        assertFalse(policy.waitFor("readFile").waits());
        assertTrue(policy.waitFor("installSkill").waits());
    }

    @Test
    void aGuardHoldsTheCallEvenWhenAnOwnerRuleAlsoAsksForIt() {
        ToolPermissions matrix = tool -> PermissionLevel.ASK;
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.of(List.of("deleteFile"))),
                List.of(floorFor("deleteFile")), matrix);

        assertEquals(ApprovalPolicy.Wait.GUARD, policy.waitFor("deleteFile"));
        assertEquals(ApprovalPolicy.Wait.OWNER_RULE, policy.waitFor("listEvents"));
    }

    @Test
    void everyRequirementIsAskedOnceForTheToolAndOnceForTheToolItFollows() {
        List<String> asked = new ArrayList<>();
        ApprovalRequirement counting = name -> {
            asked.add(name);
            return false;
        };
        ApprovalPolicy policy = new ApprovalPolicy(config(Optional.empty()), List.of(counting), ALLOW_ALL);

        policy.waitFor("runCommand");
        assertEquals(List.of("runCommand"), asked);

        asked.clear();
        policy.waitFor("startJob");
        assertEquals(List.of("startJob", "runCommand"), asked);
    }

    private static ApprovalConfig config(Optional<List<String>> tools) {
        return new ApprovalConfig() {
            @Override
            public Optional<List<String>> tools() {
                return tools;
            }

            @Override
            public Duration expiry() {
                return Duration.ofHours(24);
            }

            @Override
            public int maxPending() {
                return 5;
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
        };
    }
}
