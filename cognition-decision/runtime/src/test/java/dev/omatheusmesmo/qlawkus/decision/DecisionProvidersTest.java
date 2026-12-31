package dev.omatheusmesmo.qlawkus.decision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.decision.DecisionModel;
import dev.langchain4j.model.decision.request.DecisionRequest;
import dev.langchain4j.model.decision.request.Question;
import dev.langchain4j.model.decision.request.TextInput;
import dev.langchain4j.model.decision.request.YesNoQuestion;
import dev.langchain4j.model.decision.response.DecisionResponse;
import dev.langchain4j.model.decision.response.YesNoAnswer;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGates;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnQuestion;
import dev.omatheusmesmo.qlawkus.config.RedactionConfig;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.redaction.Redaction;
import io.opentelemetry.api.OpenTelemetry;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;

/** Which decision model answers, and that turning the local one on keeps the text off the remote one. */
class DecisionProvidersTest {

    private static final TurnQuestion DURABLE = new TurnQuestion("durable-fact", "Did the user state a durable fact?");
    private static final List<ChatMessage> TURN = List.of(UserMessage.from("Always use dark mode"));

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
    void theLocalModelFindsContradictionsWithItsOwnThreshold() {
        assertTrue(contradictions(OllamaSettings.on(0.5, 0.95), scoring(0.8)).contradicts("Example fact", "Another"));
        assertFalse(contradictions(OllamaSettings.on(0.5, 0.75), scoring(0.79)).contradicts("Example fact", "Another"));
        assertEquals(0, remoteCalls.get());
    }

    @Test
    void theQuestionSaysWhatCountsAsAContradiction() {
        List<Question> asked = new ArrayList<>();
        DecisionModel recording = new DecisionModel() {
            @Override
            public DecisionResponse doDecide(DecisionRequest request) {
                asked.addAll(request.questions().values());
                return DecisionResponse.builder().answer("contradicting-fact", YesNoAnswer.from(0.1)).build();
            }
        };

        contradictions(OllamaSettings.on(0.5, 0.75), recording).contradicts("Example fact", "Another");

        YesNoQuestion question = assertInstanceOf(YesNoQuestion.class, asked.getFirst());
        assertTrue(question.yesWhen().contains("both cannot be true today"));
        assertTrue(question.noWhen().contains("different things"));
    }

    @Test
    void withNoModelNothingIsAContradiction() {
        DecisionProviders none = new DecisionProviders(new RemoteSettings(),
                new NvidiaDecisionModel(new RemoteSettings(), new SmallRyeConfigBuilder().build(), Redaction.disabled()),
                OllamaSettings.off(), null, Redaction.disabled());

        assertFalse(new DecisionContradictionJudge(none, call()).contradicts("Example fact", "Another"));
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
        assertEquals(0.9, active.thresholds().contradiction());
    }

    @Test
    void neitherModelReceivesAValueTheOwnerHides() {
        List<String> received = new ArrayList<>();
        NvidiaDecisionModel recordingRemote = new NvidiaDecisionModel(new ChatModel() {
            @Override
            public ChatResponse chat(ChatRequest request) {
                received.add(((UserMessage) request.messages().getLast()).singleText());
                throw new IllegalStateException("seen enough");
            }
        }, "remote-fixture", hidingEmails());
        DecisionModel recordingLocal = new DecisionModel() {
            @Override
            public DecisionResponse doDecide(DecisionRequest request) {
                received.add(((TextInput) request.input()).text());
                throw new IllegalStateException("seen enough");
            }
        };
        List<ChatMessage> turn = List.of(UserMessage.from("Write to jane@example.com"));

        for (OllamaDecisionConfig ollama : List.of(OllamaSettings.off(), OllamaSettings.on(0.5, 0.75))) {
            DecisionTurnGate gate = new DecisionTurnGate(
                    new DecisionProviders(new RemoteSettings(), recordingRemote, ollama, recordingLocal, hidingEmails()),
                    call());
            assertThrows(RuntimeException.class, () -> gate.worthIt(DURABLE, turn));
        }

        assertEquals(2, received.size());
        received.forEach(text -> assertTrue(text.contains("Write to [EMAIL]"), text));
    }

    @Test
    void onlyTheAddressOfTheModelInUseIsLetThrough() {
        SmallRyeConfig config = new SmallRyeConfigBuilder()
                .withDefaultValue("quarkus.langchain4j.ollama.\"" + OllamaDecisionModelName.NAME + "\".base-url",
                        "http://ollama.example:11434")
                .build();
        NvidiaDecisionModel withoutKey = new NvidiaDecisionModel(new RemoteSettings(), config, Redaction.disabled());

        assertEquals(List.of(URI.create("http://ollama.example:11434")),
                new DecisionEndpoints(OllamaSettings.on(0.5, 0.75), remote, config).endpoints());
        assertEquals(List.of(URI.create(NvidiaDecisionModel.NVIDIA_ENDPOINT)),
                new DecisionEndpoints(OllamaSettings.off(), remote, config).endpoints());
        assertEquals(List.of(), new DecisionEndpoints(OllamaSettings.off(), withoutKey, config).endpoints());
    }

    private static Redaction hidingEmails() {
        return new Redaction(new Settings(true, Set.of(RedactionConfig.BuiltIn.EMAIL),
                Map.of(), true, Duration.ofSeconds(5)), AgentMeters.disabled());
    }

    private DecisionProviders providers(OllamaDecisionConfig ollama, DecisionModel local) {
        return new DecisionProviders(new RemoteSettings(), remote, ollama, local, Redaction.disabled());
    }

    private DecisionTurnGate gate(OllamaDecisionConfig ollama, DecisionModel local) {
        return new DecisionTurnGate(providers(ollama, local), call());
    }

    private DecisionDuplicateJudge judge(OllamaDecisionConfig ollama, DecisionModel local) {
        return new DecisionDuplicateJudge(providers(ollama, local), call());
    }

    private DecisionContradictionJudge contradictions(OllamaDecisionConfig ollama, DecisionModel local) {
        return new DecisionContradictionJudge(providers(ollama, local), call());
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

        @Override
        public double contradictionThreshold() {
            return 0.9;
        }
    }

    private record Settings(boolean enabled, Set<RedactionConfig.BuiltIn> detectors, Map<String, String> patterns,
            boolean restoreInReplies, Duration budget) implements RedactionConfig {
    }
}
