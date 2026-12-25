package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.UnattendedFloor;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.DynamicToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class CrewApprovalRequirementTest {

    private static final String WORKER = "qlawkus-crew-0123456789abcdef-research";

    private final AgentDeliveryContext delivery = new AgentDeliveryContext();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final AgentMeters meters = new AgentMeters(registry);
    private final CrewApprovalRequirement requirement = new CrewApprovalRequirement(new UnattendedFloor(
            new ToolAccessRegistry(List.of(
                    new ToolAccessEntry("listEvents", AccessClass.READ, AccessSource.INFERRED, "Bean#listEvents"),
                    new ToolAccessEntry("sendEmail", AccessClass.SEND, AccessSource.INFERRED, "Bean#sendEmail"),
                    new ToolAccessEntry("cancelCrew", AccessClass.UPDATE, AccessSource.INFERRED, "Bean#cancelCrew"))),
            List.of(tool -> Optional.of(new DynamicToolAccess(AccessClass.DELETE, "destructiveHint")))),
            delivery, meters);

    @AfterEach
    void clear() {
        delivery.clear();
    }

    @Test
    void aWorkerSendIsCountedOnceAsACrewFloorHold() {
        delivery.set(WORKER, "telegram", "42");

        assertTrue(requirement.requires("sendEmail"));

        assertEquals(1.0, holds("crew", "floor"));
    }

    @Test
    void aWorkerToolClassifiedOnlyByDestructiveHintIsCountedAsACrewFloorHold() {
        delivery.set(WORKER, "telegram", "42");

        assertTrue(requirement.requires("remote_drop"));

        assertEquals(1.0, holds("crew", "floor"));
    }

    @Test
    void aWorkerReadAndTheCancelRefusalAreNotCounted() {
        delivery.set(WORKER, "telegram", "42");

        assertFalse(requirement.requires("listEvents"));
        assertFalse(requirement.requires("cancelCrew"));

        assertTrue(registry.find(AgentMeters.APPROVAL_UNATTENDED).counters().isEmpty());
    }

    @Test
    void theOwnersOwnTurnIsNeverCounted() {
        delivery.set("telegram:42", "telegram", "42");

        assertFalse(requirement.requires("sendEmail"));

        assertTrue(registry.find(AgentMeters.APPROVAL_UNATTENDED).counters().isEmpty());
    }

    private double holds(String source, String reason) {
        Counter counter = registry.find(AgentMeters.APPROVAL_UNATTENDED)
                .tags("source", source, "reason", reason).counter();
        return counter == null ? 0.0 : counter.count();
    }
}
