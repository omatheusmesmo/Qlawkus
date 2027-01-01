package dev.omatheusmesmo.qlawkus.triggers;

import static dev.omatheusmesmo.qlawkus.triggers.TriggerDecision.ACCEPTED;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerDecision.PAUSED;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerFixture.NAME;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerFixture.SECRET;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.autonomy.AutonomyGate;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomySource;

class TriggerPauseTest {

    private final AtomicInteger runs = new AtomicInteger();

    @Test
    void aPausedAgentDoesNotStartATriggerTurn() {
        AtomicBoolean asked = new AtomicBoolean();
        AutonomyGate paused = new AutonomyGate() {

            @Override
            public boolean paused() {
                return true;
            }

            @Override
            public boolean holds(AutonomySource source) {
                asked.set(source == AutonomySource.TRIGGER);
                return true;
            }
        };

        assertEquals(PAUSED, accept(paused).decision());
        assertEquals(0, runs.get());
        assertTrue(asked.get());
    }

    @Test
    void aGateClosedByTheSpendingLimitHoldsTheTriggerToo() {
        AutonomyGate spent = new AutonomyGate() {

            @Override
            public boolean paused() {
                return false;
            }

            @Override
            public boolean closed() {
                return true;
            }
        };

        assertEquals(PAUSED, accept(spent).decision());
        assertEquals(0, runs.get());
    }

    @Test
    void anOpenGateLetsTheTurnStart() {
        assertEquals(ACCEPTED, accept(AutonomyGate.OPEN).decision());
        assertEquals(1, runs.get());
    }

    private TriggerResult accept(AutonomyGate gate) {
        TriggerIngress ingress = TriggerFixture.ingress(TriggerFixture.trigger(SECRET, 16384, 6), gate,
                turn -> runs.incrementAndGet());
        return ingress.accept(NAME, "Bearer " + SECRET, null, "{}".getBytes(StandardCharsets.UTF_8));
    }
}
