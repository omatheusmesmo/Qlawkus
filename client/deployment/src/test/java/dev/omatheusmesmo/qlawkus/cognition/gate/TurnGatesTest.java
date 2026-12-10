package dev.omatheusmesmo.qlawkus.cognition.gate;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TurnGatesTest {

    private static final TurnQuestion QUESTION =
            new TurnQuestion("durable-fact", "Does this exchange state a durable fact about the user?");
    private static final List<ChatMessage> MESSAGES = List.of(new UserMessage("I prefer Vim"));

    @Test
    void aGateAnsweringNoSkipsTheTurnAndCountsASkip() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TurnGates gates = new TurnGates((question, messages) -> false, new AgentMeters(registry));

        assertFalse(gates.worthIt(QUESTION, MESSAGES));
        assertEquals(1.0, outcomeCount(registry, "durable-fact", AgentMeters.GATE_SKIP));
    }

    @Test
    void aGateAnsweringYesPassesTheTurnAndCountsAPass() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TurnGates gates = new TurnGates((question, messages) -> true, new AgentMeters(registry));

        assertTrue(gates.worthIt(QUESTION, MESSAGES));
        assertEquals(1.0, outcomeCount(registry, "durable-fact", AgentMeters.GATE_PASS));
    }

    @Test
    void aGateThatThrowsFailsOpenAndCountsAnError() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TurnGates gates = new TurnGates((question, messages) -> {
            throw new IllegalStateException("decision model unavailable");
        }, new AgentMeters(registry));

        assertTrue(gates.worthIt(QUESTION, MESSAGES), "a broken gate must not silence the extractor");
        assertEquals(1.0, outcomeCount(registry, "durable-fact", AgentMeters.GATE_ERROR));
    }

    @Test
    void theGateIsConsultedOnTheBatchWorkload() {
        AtomicReference<String> workload = new AtomicReference<>();
        TurnGates gates = new TurnGates((question, messages) -> {
            workload.set(WorkloadContext.current());
            return true;
        }, AgentMeters.disabled());

        gates.worthIt(QUESTION, MESSAGES);

        assertEquals(WorkloadContext.BATCH, workload.get());
    }

    @Test
    void theDefaultGateLetsEveryTurnThrough() {
        assertTrue(new PassThroughTurnGate().worthIt(QUESTION, MESSAGES));
    }

    @Test
    void aQuestionNeedsAnIdAndAText() {
        assertThrows(IllegalArgumentException.class, () -> new TurnQuestion(" ", "Is it?"));
        assertThrows(IllegalArgumentException.class, () -> new TurnQuestion("durable-fact", ""));
    }

    @Test
    void aGateFailureNamesItsClassAndTheAction() {
        TurnGates gates = new TurnGates((question, messages) -> {
            throw new IllegalStateException("decision model unavailable");
        }, AgentMeters.disabled());

        List<String> warnings = warningsWhile(() -> gates.worthIt(QUESTION, MESSAGES));

        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("IllegalStateException"), warnings.get(0));
        assertTrue(warnings.get(0).contains("running the generation anyway"), warnings.get(0));
        assertTrue(warnings.get(0).contains("qlawkus.decision.nvidia"), warnings.get(0));
    }

    @Test
    void anOpenCircuitBreakerIsReportedOnceAcrossTurns() {
        TurnGates gates = new TurnGates((question, messages) -> {
            throw new CircuitBreakerOpenException("decision breaker open");
        }, AgentMeters.disabled());

        List<String> warnings = warningsWhile(() -> {
            for (int turn = 0; turn < 3; turn++) {
                assertTrue(gates.worthIt(QUESTION, MESSAGES));
            }
        });

        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("circuit breaker is open"), warnings.get(0));
        assertFalse(warnings.get(0).contains("unreachable"), warnings.get(0));
        assertTrue(warnings.get(0).contains("qlawkus.decision.nvidia"), warnings.get(0));
    }

    @Test
    void theBreakerWarningReturnsOnceTheGateHasRecovered() {
        AtomicInteger calls = new AtomicInteger();
        TurnGates gates = new TurnGates((question, messages) -> switch (calls.incrementAndGet()) {
            case 2 -> true;
            default -> throw new CircuitBreakerOpenException("decision breaker open");
        }, AgentMeters.disabled());

        List<String> warnings = warningsWhile(() -> {
            for (int turn = 0; turn < 4; turn++) {
                gates.worthIt(QUESTION, MESSAGES);
            }
        });

        assertEquals(2, warnings.size(), warnings.toString());
    }

    @Test
    void unreadableAnswerIsDiagnosableFromOneWarningAndBreakerKeepsItsCause() {
        AtomicInteger calls = new AtomicInteger();
        TurnGates gates = new TurnGates((question, messages) -> {
            if (calls.incrementAndGet() == 1) {
                throw new DecisionAnswerException("fixture-model", "\nUnrelatedAnswerBeyondTwentyCharacters",
                        "missing a yes/no distribution");
            }
            throw new CircuitBreakerOpenException("decision breaker open");
        }, AgentMeters.disabled());

        List<String> warnings = warningsWhile(() -> {
            assertTrue(gates.worthIt(QUESTION, MESSAGES));
            assertTrue(gates.worthIt(QUESTION, MESSAGES));
        });

        assertEquals(2, warnings.size());
        assertTrue(warnings.get(0).contains("fixture-model"), warnings.get(0));
        assertTrue(warnings.get(0).contains("UnrelatedAnswerBeyon"), warnings.get(0));
        assertFalse(warnings.get(0).contains("Characters"), warnings.get(0));
        assertFalse(warnings.get(0).contains("\n"), warnings.get(0));
        assertTrue(warnings.get(0).contains("answered in a form the gate cannot read"), warnings.get(0));
        assertTrue(warnings.get(1).contains("answered in a form the gate cannot read"), warnings.get(1));
        assertFalse(warnings.get(1).contains("unreachable"), warnings.get(1));
    }

    @Test
    void transportFailureKeepsUnreachableGuidanceWhenBreakerOpens() {
        AtomicInteger calls = new AtomicInteger();
        TurnGates gates = new TurnGates((question, messages) -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("provider unavailable");
            }
            throw new CircuitBreakerOpenException("decision breaker open");
        }, AgentMeters.disabled());

        List<String> warnings = warningsWhile(() -> {
            gates.worthIt(QUESTION, MESSAGES);
            gates.worthIt(QUESTION, MESSAGES);
        });

        assertEquals(2, warnings.size());
        assertTrue(warnings.get(1).contains("unreachable or misconfigured"), warnings.get(1));
    }

    private static List<String> warningsWhile(Runnable action) {
        List<String> warnings = new CopyOnWriteArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()
                        && TurnGates.class.getName().equals(record.getLoggerName())) {
                    warnings.add(record.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger root = Logger.getLogger("");
        root.addHandler(handler);
        try {
            action.run();
        } finally {
            root.removeHandler(handler);
        }
        return List.copyOf(warnings);
    }

    private static double outcomeCount(SimpleMeterRegistry registry, String question, String outcome) {
        return registry.get(AgentMeters.TURN_GATE)
                .tag("question", question)
                .tag("outcome", outcome)
                .counter()
                .count();
    }
}
