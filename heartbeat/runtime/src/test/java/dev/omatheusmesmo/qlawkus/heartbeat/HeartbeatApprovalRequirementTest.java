package dev.omatheusmesmo.qlawkus.heartbeat;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HeartbeatApprovalRequirementTest {

    private final AgentDeliveryContext delivery = new AgentDeliveryContext();
    private final HeartbeatApprovalRequirement requirement = new HeartbeatApprovalRequirement(
            new ToolAccessRegistry(List.of(
                    new ToolAccessEntry("listEvents", AccessClass.READ, AccessSource.INFERRED, "Calendar#listEvents"),
                    new ToolAccessEntry("sendEmail", AccessClass.SEND, AccessSource.INFERRED, "Gmail#sendEmail"))),
            delivery);

    @AfterEach
    void clear() {
        delivery.clear();
    }

    @Test
    void duringAHeartbeatEveryToolThatIsNotAReadWaitsForTheOwner() {
        delivery.set(ConversationId.HEARTBEAT, "discord", "chat");
        assertFalse(requirement.requires("listEvents"));
        assertTrue(requirement.requires("sendEmail"));
        assertTrue(requirement.requires("someToolTheBuildNeverSaw"));
    }

    @Test
    void theOwnersOwnConversationIsNotAffected() {
        delivery.set(ConversationId.SHARED, "discord", "chat");
        assertFalse(requirement.requires("sendEmail"));
        delivery.clear();
        assertFalse(requirement.requires("sendEmail"));
    }
}
