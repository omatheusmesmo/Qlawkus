package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import dev.omatheusmesmo.qlawkus.triggers.TriggerApprovalRequirement;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * What waits for the owner in a trigger turn, through the real {@link ApprovalPolicy} with the permission
 * matrix stubbed: a tool the matrix marks {@code ask} waits as in any other turn, and a delete or a send
 * waits on top of it.
 */
class TriggerApprovalTest {

    private final AgentDeliveryContext delivery = new AgentDeliveryContext();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final AgentMeters meters = new AgentMeters(registry);
    private final ToolAccessRegistry access = new ToolAccessRegistry(List.of(
            entry("listEvents", AccessClass.READ),
            entry("createIssue", AccessClass.UPDATE),
            entry("deleteFile", AccessClass.DELETE),
            entry("sendEmail", AccessClass.SEND)));
    private final ApprovalRequirement trigger = new TriggerApprovalRequirement(new UnattendedFloor(access), delivery,
            meters);
    private final ApprovalPolicy policy = new ApprovalPolicy(config(), List.of(trigger),
            tool -> tool.equals("createIssue") ? PermissionLevel.ASK : PermissionLevel.ALLOW);

    @AfterEach
    void clear() {
        delivery.clear();
    }

    @Test
    void aToolTheMatrixMarksAskWaitsInATriggerTurn() {
        delivery.set(ConversationId.trigger("github-deploy"), "telegram", "chat-1", true);

        assertTrue(policy.requires("createIssue"));
        assertFalse(policy.requires("listEvents"));
    }

    @Test
    void aDeleteOrASendWaitsInATriggerTurnWhateverTheMatrixSays() {
        delivery.set(ConversationId.trigger("github-deploy"), "telegram", "chat-1", true);

        assertTrue(policy.requires("deleteFile"));
        assertTrue(policy.requires("sendEmail"));
        assertEquals(2.0, holds("trigger", "floor"));
    }

    @Test
    void theOwnersOwnConversationIsNotAffected() {
        delivery.set(ConversationId.SHARED, "telegram", "chat-1");

        assertFalse(policy.requires("deleteFile"));
        assertFalse(policy.requires("sendEmail"));
        assertTrue(registry.find(AgentMeters.APPROVAL_UNATTENDED).counters().isEmpty());
    }

    private double holds(String source, String reason) {
        Counter counter = registry.find(AgentMeters.APPROVAL_UNATTENDED)
                .tags("source", source, "reason", reason).counter();
        return counter == null ? 0.0 : counter.count();
    }

    private static ToolAccessEntry entry(String tool, AccessClass accessClass) {
        return new ToolAccessEntry(tool, accessClass, AccessSource.INFERRED, "Bean#" + tool);
    }

    private static ApprovalConfig config() {
        return new ApprovalConfig() {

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
        };
    }
}
