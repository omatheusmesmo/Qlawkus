package dev.omatheusmesmo.qlawkus.approval;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.notContaining;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.agent.AgentStream;
import dev.omatheusmesmo.qlawkus.agent.ReplyLanguageResolver;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * The language of a card is decided by the model when the card is written, which happens on the thread that runs the
 * tools of a streamed turn. A failure there is silent, the card only comes out in English.
 */
@QuarkusTest
@ConnectWireMock
@TestProfile(ApprovalCardOfAStreamTest.GatedShell.class)
class ApprovalCardOfAStreamTest {

    private static final String CHAT = "/api/chat";
    private static final String DECISION = "LANGUAGE_DECISION";

    WireMock wiremock;

    @Inject
    AgentStream agent;

    @Inject
    ApprovalService approvals;

    @Inject
    ReplyLanguageResolver languages;

    private final String conversation = "card-" + UUID.randomUUID();

    @BeforeEach
    void theModelCallsTheGatedToolOnce() {
        wiremock.resetMappings();
        wiremock.resetScenarios();
        wiremock.resetRequests();
        wiremock.register(post(urlEqualTo(CHAT)).atPriority(1).withRequestBody(containing(DECISION))
                .willReturn(okJson(reply("\"content\":\"pt\""))));
        round("Started", "asked", "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"runCommand\","
                + "\"arguments\":{\"command\":\"date\"}}}]");
        round("asked", "asked", "\"content\":\"Aguardando.\"");
    }

    @Test
    void theCardIsInTheLanguageOfTheMessageThatRaisedItAndCostsOneDecision() {
        assertFalse(agent.stream(conversation, "roda o comando date").collect().asList().await()
                .atMost(Duration.ofSeconds(30)).isEmpty());

        assertEquals("pt", languages.lastDecided(conversation));
        List<ApprovalRequest> raised = approvals.list().stream()
                .filter(request -> conversation.equals(request.memoryId())).toList();
        assertEquals(1, raised.size());
        assertEquals("pt", approvals.cardFor(raised.getFirst()).language());
        assertEquals(1, wiremock.find(postRequestedFor(urlEqualTo(CHAT)).withRequestBody(containing(DECISION))).size());
    }

    private void round(String state, String next, String message) {
        wiremock.register(post(urlEqualTo(CHAT)).atPriority(2).withRequestBody(notContaining(DECISION))
                .withRequestBody(matchingJsonPath("$.tools[0]"))
                .inScenario(conversation).whenScenarioStateIs(state).willReturn(okJson(reply(message)))
                .willSetStateTo(next));
    }

    private static String reply(String message) {
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"2026-11-19T00:00:00Z\",\"message\":{\"role\":\"assistant\","
                + message + "},\"done\":true,\"done_reason\":\"stop\",\"prompt_eval_count\":5,\"eval_count\":3}";
    }

    public static class GatedShell implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.approval.tools", "runCommand",
                    "qlawkus.reply-language.enabled", "true",
                    "qlawkus.agent.active-memory.enabled", "false",
                    "qlawkus.agent.semantic-extractor.enabled", "false",
                    "qlawkus.skills.extractor.enabled", "false");
        }
    }
}
