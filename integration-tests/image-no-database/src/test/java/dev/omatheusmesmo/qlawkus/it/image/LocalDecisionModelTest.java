package dev.omatheusmesmo.qlawkus.it.image;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGate;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnQuestion;
import dev.omatheusmesmo.qlawkus.cognition.review.ContradictionJudge;
import dev.omatheusmesmo.qlawkus.cognition.review.DuplicateJudge;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * The published image can take its post-turn decisions from a model on the owner's Ollama, chosen by runtime
 * settings alone: the model named there is the one asked, not the one the extension fixed at build time. The list of hosts
 * is enforced and empty, which must not keep the agent from that model.
 */
@QuarkusTest
@ConnectWireMock
@TestProfile(LocalDecisionModelTest.LocalDecisions.class)
class LocalDecisionModelTest {

    private static final String DECISIONS = "/v1/systemone";
    private static final TurnQuestion DURABLE = new TurnQuestion("durable-fact", "Did the user state a durable fact?");
    private static final List<ChatMessage> TURN = List.of(UserMessage.from("Always use dark mode"));

    WireMock wiremock;

    @Inject
    TurnGate gate;

    @Inject
    DuplicateJudge judge;

    @Inject
    ContradictionJudge contradictions;

    @Test
    void theModelNamedAtRuntimeDecidesWhetherATurnIsWorthAGeneration() {
        answer("durable-fact", 0.2);
        assertFalse(gate.worthIt(DURABLE, TURN));

        answer("durable-fact", 0.9);
        assertTrue(gate.worthIt(DURABLE, TURN));

        wiremock.verifyThat(2, postRequestedFor(urlEqualTo(DECISIONS))
                .withRequestBody(matchingJsonPath("$.model", equalTo("runtime-model")))
                .withRequestBody(matchingJsonPath("$.questions.durable-fact.instructions", equalTo(DURABLE.text()))));
    }

    @Test
    void theSameModelJudgesTwoCloseFacts() {
        answer("duplicate-fact", 0.7);

        assertFalse(judge.sameFact("Example fact", "Example fact, corrected"));
    }

    @Test
    void theSameModelIsToldWhatCountsAsAContradiction() {
        answer("contradicting-fact", 0.85);

        assertTrue(contradictions.contradicts("Example fact", "Example fact, corrected"));

        wiremock.verifyThat(1, postRequestedFor(urlEqualTo(DECISIONS)).withRequestBody(
                matchingJsonPath("$.questions.contradicting-fact.criteria.true", containing("both cannot be true today"))));
    }

    private void answer(String question, double yes) {
        wiremock.register(post(urlEqualTo(DECISIONS)).willReturn(okJson("""
                {"model":"runtime-model","answers":{"%s":{"type":"noul","noul":%s}},
                 "usage":{"input_tokens":10,"output_tokens":0}}""".formatted(question, yes))));
    }

    public static class LocalDecisions implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.egress.mode", "enforce",
                    "qlawkus.decision.ollama.enabled", "true",
                    "qlawkus.decision.ollama.model", "runtime-model",
                    "quarkus.langchain4j.ollama.\"decision\".base-url",
                    "http://localhost:${quarkus.wiremock.devservices.port}");
        }
    }
}
