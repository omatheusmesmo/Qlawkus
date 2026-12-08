package dev.omatheusmesmo.qlawkus.it.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicReference;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPolicy;
import dev.omatheusmesmo.qlawkus.heartbeat.AgentHeartbeatTurn;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import io.quarkus.arc.Arc;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class AgentHeartbeatTurnTest {

    @Inject
    AgentHeartbeatTurn turn;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    ApprovalPolicy approvals;

    @InjectMock
    AgentRunner agent;

    @InjectMock
    WorkingMemoryStore memory;

    @Test
    void runsThePromptInItsOwnConversationWithTheOwnerChatAndWaitsForDeletesOnlyThere() {
        var seen = new AtomicReference<String>();
        Mockito.when(agent.chat(Mockito.eq(ConversationId.HEARTBEAT), Mockito.anyString())).thenAnswer(call -> {
            seen.set(String.join("|", WorkloadContext.current(), delivery.memoryId(), delivery.providerId(),
                    delivery.chatId(), String.valueOf(Arc.container().requestContext().isActive()),
                    String.valueOf(approvals.requires("cancelScheduledTask")),
                    String.valueOf(approvals.requires("scheduleTask")),
                    String.valueOf(approvals.requires("heartbeatStatus")),
                    String.valueOf(delivery.unattended())));
            return "HEARTBEAT_OK";
        });

        String reply = turn.run("Check the logs.", new TaskDestination("discord", "owner-chat"));

        assertEquals("HEARTBEAT_OK", reply);
        assertEquals("batch|" + ConversationId.HEARTBEAT + "|discord|owner-chat|true|true|false|false|true", seen.get());
        Mockito.verify(memory, Mockito.times(2)).deleteMessages(ConversationId.HEARTBEAT);
        assertFalse(delivery.hasDeliveryInfo());
        assertFalse(delivery.unattended());
        assertFalse(approvals.requires("cancelScheduledTask"));
    }

    @Test
    void clearsTheConversationAndTheDeliveryWhenTheTurnFails() {
        Mockito.when(agent.chat(Mockito.eq(ConversationId.HEARTBEAT), Mockito.anyString()))
                .thenThrow(new IllegalStateException("provider down fixture"));

        try {
            turn.run("Check the logs.", null);
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("fixture"));
        }

        Mockito.verify(memory, Mockito.times(2)).deleteMessages(ConversationId.HEARTBEAT);
        assertFalse(approvals.requires("cancelScheduledTask"));
    }
}
