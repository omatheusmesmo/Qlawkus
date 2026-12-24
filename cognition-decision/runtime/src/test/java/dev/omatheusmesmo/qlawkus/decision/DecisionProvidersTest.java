package dev.omatheusmesmo.qlawkus.decision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.decision.DecisionModel;
import dev.langchain4j.model.decision.request.DecisionRequest;
import dev.langchain4j.model.decision.response.DecisionResponse;
import dev.langchain4j.model.decision.response.YesNoAnswer;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGates;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnQuestion;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.opentelemetry.api.OpenTelemetry;
import org.junit.jupiter.api.Test;

/** Which decision model answers, and that turning the local one on keeps the text off the remote one. */
class DecisionProvidersTest {

    private static final TurnQuestion DURABLE = new TurnQuestion("durable-fact", "Did the user state a durable fact?");
    private static final List<ChatMessage> TURN =
            List.of(UserMessage.from("Always use dark mode"));

    private final AtomicInteger remoteCalls = new AtomicInteger();
    private final NvidiaDecisionModel remote = new NvidiaDecisionModel(new ChatModel() {
        @Override
        public ChatResponse chat(ChatRequest request) {
            remoteCalls.incrementAndGet();
            throw new IllegalStateException("the remote model was asked");
        }
    });

    @Test
    void theLocalModelAnswersWithItsOwnThresholdsWhenItIsOn() {
        assertFalse(gate(OllamaSettings.on(0.8, 0.75), scoring(0.7)).worthIt(DURABLE, TURN));
        assertTrue(gate(OllamaSettings.on(0.6, 0.75), scoring(0.7)).worthIt(DURABLE, TURN));
        assertEquals(0, remoteCalls.get());
    }

    @Test
    void theLocalModelJudgesDuplicatesWithItsOwnThreshold() {
        assertTrue(judge(OllamaSettings.on(0.5, 0.75), scoring(0.8)).sameFact("Example fact", "Example fact again"));
        assertFalse(judge(OllamaSettings.on(0.5, 0.75), scoring(0.7)).sameFact("Example fact", "Another fact"));
        assertEquals(0, remoteCalls.get());
    }

    @Test
    void aLocalModelThatFailsRunsTheGenerationAndNeverAsksTheRemoteOne() {
        DecisionModel failing = new DecisionModel() {
            @Override
            public DecisionResponse doDecide(DecisionRequest request) {
                throw new IllegalStateException("connection refused");
            }
        };
        TurnGates gates = new TurnGates(gate(OllamaSettings.on(0.5, 0.75), failing), AgentMeters.disabled());

        assertTrue(gates.worthIt(DURABLE, TURN));
        assertEquals(0, remoteCalls.get());
    }

    @Test
    void withTheLocalModelOffTheRemoteOneKeepsAnswering() {
        DecisionProvider active = providers(OllamaSettings.off(), scoring(0.7)).active().orElseThrow();

        assertEquals("nvidia", active.name());
        assertEquals(0.9, active.thresholds().duplicate());
    }

    private DecisionProviders providers(OllamaDecisionConfig ollama, DecisionModel local) {
        return new DecisionProviders(new RemoteSettings(), remote, ollama, local);
    }

    private DecisionTurnGate gate(OllamaDecisionConfig ollama, DecisionModel local) {
        return new DecisionTurnGate(providers(ollama, local), call());
    }

    private DecisionDuplicateJudge judge(OllamaDecisionConfig ollama, DecisionModel local) {
        return new DecisionDuplicateJudge(providers(ollama, local), call());
    }

    private static DecisionCall call() {
        return new DecisionCall(AgentMeters.disabled(), OpenTelemetry.noop().getTracer("test"));
    }

    private static DecisionModel scoring(double yes) {
        return new DecisionModel() {
            @Override
            public DecisionResponse doDecide(DecisionRequest request) {
                String id = request.questions().keySet().iterator().next();
                return DecisionResponse.builder().answer(id, YesNoAnswer.from(yes)).build();
            }
        };
    }

    private record RemoteSettings() implements NvidiaDecisionConfig {
        @Override
        public boolean enabled() {
            return true;
        }

        @Override
        public Optional<String> apiKey() {
            return Optional.empty();
        }

        @Override
        public String model() {
            return "remote-fixture";
        }

        @Override
        public double durableFactThreshold() {
            return 0.5;
        }

        @Override
        public double reusableProcedureThreshold() {
            return 0.5;
        }

        @Override
        public double achievementThreshold() {
            return 0.5;
        }

        @Override
        public double duplicateThreshold() {
            return 0.9;
        }
    }
}
