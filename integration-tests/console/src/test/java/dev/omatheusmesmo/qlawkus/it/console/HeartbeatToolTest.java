package dev.omatheusmesmo.qlawkus.it.console;

import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovedExecution;
import dev.omatheusmesmo.qlawkus.heartbeat.HeartbeatTool;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class HeartbeatToolTest {

    @Inject
    @QlawTool(capturePayload = false)
    HeartbeatTool tool;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    OwnerChatDirectory chats;

    @Test
    void requiresTheConfiguredPrincipalOrMostRecentlyAcceptedOwnerChat() {
        try {
            assertDenied();
            delivery.restore(new AgentDeliveryContext.Snapshot("fixture", "rest", null, "other"));
            assertDenied();
            delivery.set("fixture", "rest", null);
            assertDenied();
            ApprovedExecution.run(() -> {
                assertConfigured();
                return null;
            });

            delivery.restore(new AgentDeliveryContext.Snapshot("fixture", "rest", null, "qlawkus"));
            assertConfigured();

            chats.remember("heartbeat-test", "accepted-test-chat");
            delivery.set("fixture", "heartbeat-test", "different-test-chat");
            assertDenied();
            delivery.set("fixture", "heartbeat-test", "accepted-test-chat");
            assertConfigured();
        } finally {
            delivery.clear();
        }
    }

    @Test
    void theOwnerChangesOneSettingAndTheModelReadsTheChecklist() {
        try {
            delivery.restore(new AgentDeliveryContext.Snapshot("fixture", "rest", null, "qlawkus"));
            tool.configureHeartbeat(true, 45, "Check the backup.", null);

            assertKept(tool.configureHeartbeat(false, null, null, null), "Heartbeat disabled. Interval 45 min");
            assertKept(tool.configureHeartbeat(null, 120, null, null), "Heartbeat disabled. Interval 120 min");
            assertKept(tool.heartbeatStatus(), "Heartbeat disabled. Interval 120 min");
        } finally {
            tool.configureHeartbeat(false, 5, "Inspect schedules.", null);
            delivery.clear();
        }
    }

    private static void assertKept(String answer, String settings) {
        assertTrue(answer.startsWith(settings), answer);
        assertTrue(answer.endsWith("Checklist:\nCheck the backup."), answer);
    }

    private void assertDenied() {
        assertTrue(tool.heartbeatStatus().contains("authorized owner conversation"));
        assertTrue(tool.configureHeartbeat(false, 5, "Inspect schedules.", null).contains("authorized owner conversation"));
    }

    private void assertConfigured() {
        assertTrue(tool.configureHeartbeat(false, 5, "Inspect schedules.", null).contains("Heartbeat disabled"));
    }
}
