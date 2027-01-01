package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.UnattendedHolds.Hold;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class UnattendedHoldsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final AgentMeters meters = new AgentMeters(registry);

    @AfterEach
    void clear() {
        UnattendedHolds.clear();
    }

    @Test
    void aRecordedHoldIsCountedOnceUnderItsSourceAndReasonAndHandedOnceToTheGate() {
        UnattendedHolds.record(meters, ConversationId.HEARTBEAT, AgentMeters.UNATTENDED_REASON_FLOOR);

        assertEquals(1.0, count("heartbeat", "floor"));
        assertEquals(Optional.of(new Hold("heartbeat", "floor")), UnattendedHolds.take());
        assertEquals(Optional.empty(), UnattendedHolds.take());
    }

    @Test
    void aCrewWorkerIsSourcedAsCrewAndAnyOtherConversationAsOther() {
        String worker = ConversationId.crew("0123456789abcdef", "research");

        UnattendedHolds.record(meters, worker, AgentMeters.UNATTENDED_REASON_FLOOR);
        assertEquals(Optional.of(new Hold("crew", "floor")), UnattendedHolds.take());

        UnattendedHolds.record(meters, "telegram:42", AgentMeters.UNATTENDED_REASON_FLOOR);
        assertEquals(Optional.of(new Hold("other", "floor")), UnattendedHolds.take());
        assertEquals(1.0, count("crew", "floor"));
        assertEquals(1.0, count("other", "floor"));
    }

    @Test
    void aTriggerIsSourcedAsTrigger() {
        UnattendedHolds.record(meters, ConversationId.trigger("github-deploy"), AgentMeters.UNATTENDED_REASON_FLOOR);

        assertEquals(Optional.of(new Hold("trigger", "floor")), UnattendedHolds.take());
        assertEquals(1.0, count("trigger", "floor"));
    }

    private double count(String source, String reason) {
        Counter counter = registry.find(AgentMeters.APPROVAL_UNATTENDED)
                .tags("source", source, "reason", reason).counter();
        return counter == null ? 0.0 : counter.count();
    }
}
