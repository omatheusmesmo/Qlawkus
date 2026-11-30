package dev.omatheusmesmo.qlawkus.heartbeat;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.UnattendedFloor;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HeartbeatApprovalRequirementTest {

    private final AgentDeliveryContext delivery = new AgentDeliveryContext();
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

    private HeartbeatApprovalRequirement requirement(HeartbeatUnattended mode) {
        return new HeartbeatApprovalRequirement(access, new UnattendedFloor(access), delivery, new Mode(mode));
    }

    private static ToolAccessEntry entry(String name, AccessClass accessClass) {
        return new ToolAccessEntry(name, accessClass, AccessSource.INFERRED, "Bean#" + name);
    }

    private record Mode(HeartbeatUnattended unattended) implements HeartbeatConfig {
        public int minimumIntervalMinutes() { return 1; }
        public int maximumDailyRuns() { return 48; }
        public int deadlineSeconds() { return 15; }
        public int ackMaxChars() { return 300; }
        public boolean enabled() { return true; }
        public int intervalMinutes() { return 30; }
        public Optional<String> prompt() { return Optional.empty(); }
        public Optional<String> provider() { return Optional.empty(); }
    }
}
