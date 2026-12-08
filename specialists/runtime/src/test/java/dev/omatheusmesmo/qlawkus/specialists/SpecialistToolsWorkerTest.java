package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;

class SpecialistToolsWorkerTest {

    private final AgentDeliveryContext delivery = new AgentDeliveryContext();

    @AfterEach
    void clear() {
        delivery.clear();
    }

    @Test
    void aCrewWorkerCanNeitherCreateNorRunSpecialists() {
        SpecialistTools tools = new SpecialistTools(null, null, delivery, CrewFixtures.admin(), null);
        delivery.set("qlawkus-crew-0123456789abcdef-research", "telegram", "42");

        assertTrue(tools.createSpecialist("worker-made", "Review.", null).startsWith("Not run"));
        assertTrue(tools.runSpecialists("worker-made", "sequence", "text").startsWith("Not run"));
    }
}
