package dev.omatheusmesmo.qlawkus.heartbeat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.UnattendedFloor;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class HeartbeatApprovalRequirementTest {

    private final AgentDeliveryContext delivery = new AgentDeliveryContext();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final AgentMeters meters = new AgentMeters(registry);
    private final ToolAccessRegistry access = new ToolAccessRegistry(List.of(
            entry("listEvents", AccessClass.READ),
            entry("createIssue", AccessClass.UPDATE),
            entry("runCommand", AccessClass.EXECUTE),
            entry("deleteFile", AccessClass.DELETE),
            entry("sendEmail", AccessClass.SEND)));

    @AfterEach
    void clear() {
        delivery.clear();
    }

    @Test
    void inMatrixModeAnAllowedWriteOrExecuteToolRunsInAHeartbeatWithoutAnApproval() {
        HeartbeatApprovalRequirement requirement = requirement(HeartbeatUnattended.MATRIX);
        delivery.set(ConversationId.HEARTBEAT, "discord", "chat");

        assertFalse(requirement.requires("listEvents"));
        assertFalse(requirement.requires("createIssue"));
        assertFalse(requirement.requires("runCommand"));
        assertFalse(requirement.requires("someToolTheBuildNeverSaw"));
    }

    @Test
    void inMatrixModeADeleteOrASendStillWaitsWhateverTheMatrixSays() {
        HeartbeatApprovalRequirement requirement = requirement(HeartbeatUnattended.MATRIX);
        delivery.set(ConversationId.HEARTBEAT, "discord", "chat");

        assertTrue(requirement.requires("deleteFile"));
        assertTrue(requirement.requires("sendEmail"));
    }

    @Test
    void inReadOnlyModeEveryToolThatIsNotAReadWaitsForTheOwner() {
        HeartbeatApprovalRequirement requirement = requirement(HeartbeatUnattended.READ_ONLY);
        delivery.set(ConversationId.HEARTBEAT, "discord", "chat");

        assertFalse(requirement.requires("listEvents"));
        assertTrue(requirement.requires("createIssue"));
        assertTrue(requirement.requires("runCommand"));
        assertTrue(requirement.requires("sendEmail"));
        assertTrue(requirement.requires("someToolTheBuildNeverSaw"));
    }

    @Test
    void theOwnersOwnConversationIsNotAffectedInEitherMode() {
        for (HeartbeatUnattended mode : HeartbeatUnattended.values()) {
            HeartbeatApprovalRequirement requirement = requirement(mode);
            delivery.set(ConversationId.SHARED, "discord", "chat");
            assertFalse(requirement.requires("sendEmail"));
            assertFalse(requirement.requires("deleteFile"));
            delivery.clear();
            assertFalse(requirement.requires("sendEmail"));
        }
    }

    @Test
    void inMatrixModeADeleteOrASendIsCountedOnceAsAFloorHoldAndAReadIsNotCounted() {
        HeartbeatApprovalRequirement requirement = requirement(HeartbeatUnattended.MATRIX);
        delivery.set(ConversationId.HEARTBEAT, "discord", "chat");

        assertFalse(requirement.requires("listEvents"));
        assertEquals(0.0, holds("heartbeat", "floor"));

        assertTrue(requirement.requires("deleteFile"));
        assertEquals(1.0, holds("heartbeat", "floor"));

        assertTrue(requirement.requires("sendEmail"));
        assertEquals(2.0, holds("heartbeat", "floor"));
        assertEquals(0.0, holds("heartbeat", "read_only"));
    }

    @Test
    void inReadOnlyModeAWriteIsCountedAsReadOnlyAndAToolTheBuildNeverSawAsUnclassified() {
        HeartbeatApprovalRequirement requirement = requirement(HeartbeatUnattended.READ_ONLY);
        delivery.set(ConversationId.HEARTBEAT, "discord", "chat");

        assertFalse(requirement.requires("listEvents"));
        assertTrue(requirement.requires("createIssue"));
        assertEquals(1.0, holds("heartbeat", "read_only"));

        assertTrue(requirement.requires("someToolTheBuildNeverSaw"));
        assertEquals(1.0, holds("heartbeat", "unclassified"));
        assertEquals(1.0, holds("heartbeat", "read_only"));
        assertEquals(0.0, holds("heartbeat", "floor"));
    }

    @Test
    void aCallOutsideTheHeartbeatIsNeverCounted() {
        HeartbeatApprovalRequirement requirement = requirement(HeartbeatUnattended.READ_ONLY);
        delivery.set(ConversationId.SHARED, "discord", "chat");

        assertFalse(requirement.requires("sendEmail"));
        assertFalse(requirement.requires("createIssue"));
        assertTrue(registry.find(AgentMeters.APPROVAL_UNATTENDED).counters().isEmpty());
    }

    private double holds(String source, String reason) {
        Counter counter = registry.find(AgentMeters.APPROVAL_UNATTENDED)
                .tags("source", source, "reason", reason).counter();
        return counter == null ? 0.0 : counter.count();
    }

    private HeartbeatApprovalRequirement requirement(HeartbeatUnattended mode) {
        return new HeartbeatApprovalRequirement(access, new UnattendedFloor(access), delivery, new Mode(mode), meters);
    }

    private static ToolAccessEntry entry(String name, AccessClass accessClass) {
        return new ToolAccessEntry(name, accessClass, AccessSource.INFERRED, "Bean#" + name);
    }

    private record Mode(HeartbeatUnattended unattended) implements HeartbeatConfig {
        public int minimumIntervalMinutes() {
            return 1;
        }

        public int maximumDailyRuns() {
            return 48;
        }

        public int deadlineSeconds() {
            return 15;
        }

        public int ackMaxChars() {
            return 300;
        }

        public boolean enabled() {
            return true;
        }

        public int intervalMinutes() {
            return 30;
        }

        public Optional<String> prompt() {
            return Optional.empty();
        }

        public Optional<String> provider() {
            return Optional.empty();
        }
    }
}
