package dev.omatheusmesmo.qlawkus.tool;

import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolProviderRequest;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.tool.shell.JobRegistry;
import dev.omatheusmesmo.qlawkus.tool.shell.PtySessionManager;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A tool that only acts on something that is already there (a job, a terminal) is left out of the request until there
 * is one, and works from the next round of the turn that made it.
 */
@QuarkusTest
@ConnectWireMock
@TestProfile(FollowUpToolsTest.OnlyTheTurn.class)
class FollowUpToolsTest {

    private static final List<String> JOB_FOLLOW_UPS = List.of("jobOutput", "jobStatus", "stopJob");
    private static final List<String> TERMINAL_FOLLOW_UPS = List.of("closeSession", "readSession", "sendInput");

    WireMock wiremock;

    @Inject
    AgentService service;

    @Inject
    AgentRunner runner;

    @Inject
    QlawToolProvider provider;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    JobRegistry jobs;

    @Inject
    PtySessionManager terminals;

    private final String token = "follow-" + UUID.randomUUID();

    @BeforeEach
    void theModelStartsAJobAndReadsItsStatus() {
        wiremock.resetMappings();
        wiremock.resetScenarios();
        round("Started", "started", reply("startJob", "{\"command\":\"echo hello\",\"label\":\"greet\"}"));
        round("started", "asked", reply("jobStatus", "{\"id\":\"nonsense\"}"));
        round("asked", "asked", reply(null, null));
        delivery.set(token, null, null);
    }

    @AfterEach
    void theTurnIsOver() {
        delivery.clear();
    }

    @Test
    void aSyncTurnFollowsUpOnTheJobItStarted() {
        assertEquals("done", service.chatSync(token, token));

        assertTheJobWasFollowedUp();
    }

    @Test
    void aStreamedTurnFollowsUpOnTheJobItStarted() {
        assertFalse(service.chatEvents(token, token)
                .collect().asList().await().atMost(Duration.ofSeconds(30)).isEmpty());

        assertTheJobWasFollowedUp();
    }

    @Test
    void aMessagingTurnFollowsUpOnTheJobItStarted() {
        assertEquals("done", runner.chat(token, token));

        assertTheJobWasFollowedUp();
    }

    @Test
    void theJobOfAConversationOffersNothingToAnother() {
        jobs.start("follow-owner", "echo hello", null, "greet");

        assertTrue(offered("follow-owner").containsAll(JOB_FOLLOW_UPS));
        List<String> elsewhere = offered("follow-other");
        assertTrue(elsewhere.containsAll(List.of("startJob", "listJobs")), elsewhere.toString());
        assertTrue(JOB_FOLLOW_UPS.stream().noneMatch(elsewhere::contains), elsewhere.toString());
    }

    @Test
    void aConversationThatUsedAToolKeepsTheOnesThatGoWithIt() {
        List<String> offered = offered("follow-refused", ToolExecutionResultMessage.from("1", "startJob", "refused"));

        assertTrue(offered.containsAll(JOB_FOLLOW_UPS), offered.toString());
        assertTrue(TERMINAL_FOLLOW_UPS.stream().noneMatch(offered::contains), offered.toString());
    }

    @Test
    void theTerminalToolsAreThereWhileATerminalIsOpen() throws Exception {
        assertTrue(TERMINAL_FOLLOW_UPS.stream().noneMatch(offered("follow-terminal")::contains));

        String terminal = terminals.startSession("cat", null, null);
        try {
            assertTrue(offered("follow-terminal").containsAll(TERMINAL_FOLLOW_UPS));
        } finally {
            terminals.closeSession(terminal);
        }

        assertTrue(TERMINAL_FOLLOW_UPS.stream().noneMatch(offered("follow-terminal")::contains));
    }

    @Test
    void aCrewWorkerAndTheCatalogOfTheOwnerHaveEveryTool() {
        String worker = ConversationId.CREW_PREFIX + "0123456789abcdef-reader";

        assertTrue(offered(worker).containsAll(JOB_FOLLOW_UPS));
        assertTrue(provider.provideTools(null).tools().keySet().stream().map(ToolSpecification::name).toList()
                .containsAll(TERMINAL_FOLLOW_UPS));

        assertTrue(provider.isDynamic());
        delivery.set(worker, null, null);
        try {
            assertFalse(provider.isDynamic());
        } finally {
            delivery.clear();
        }
    }

    private List<String> offered(String conversation, ChatMessage... messages) {
        return provider.provideTools(ToolProviderRequest.builder()
                .invocationContext(InvocationContext.builder().chatMemoryId(conversation).build())
                .userMessage(UserMessage.from("hello")).messages(List.of(messages)).build())
                .tools().keySet().stream().map(ToolSpecification::name).toList();
    }

    private void assertTheJobWasFollowedUp() {
        List<JsonNode> rounds = requests();
        assertEquals(3, rounds.size());

        List<String> first = names(rounds.getFirst());
        assertTrue(first.contains("startJob"), first.toString());
        assertTrue(JOB_FOLLOW_UPS.stream().noneMatch(first::contains), first.toString());

        List<String> second = names(rounds.get(1));
        assertEquals(first, second.subList(0, first.size()), "the tools already sent keep their place");
        assertEquals(JOB_FOLLOW_UPS, second.subList(first.size(), second.size()));

        JsonNode result = rounds.get(2).path("messages").valueStream().toList().getLast();
        assertEquals("tool", result.path("role").asString());
        assertTrue(result.path("content").asString().contains("nonsense"), result.toString());
    }

    private List<JsonNode> requests() {
        return wiremock.find(postRequestedFor(urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing(token)).withRequestBody(matchingJsonPath("$.tools[0]"))).stream()
                .map(request -> JsonMapper.shared().readTree(request.getBodyAsString()))
                .sorted(Comparator.comparingInt(body -> body.path("messages").size())).toList();
    }

    private static List<String> names(JsonNode body) {
        return StreamSupport.stream(body.path("tools").spliterator(), false)
                .map(tool -> tool.at("/function/name").asString()).toList();
    }

    private void round(String state, String next, String body) {
        wiremock.register(post(urlEqualTo("/api/chat")).withRequestBody(WireMock.containing(token))
                .withRequestBody(matchingJsonPath("$.tools[0]"))
                .inScenario(token).whenScenarioStateIs(state).willReturn(okJson(body)).willSetStateTo(next));
    }

    private static String reply(String tool, String arguments) {
        String message = tool == null ? "\"content\":\"done\""
                : "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"" + tool + "\",\"arguments\":" + arguments
                        + "}}]";
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"2026-11-19T00:00:00Z\",\"message\":{\"role\":\"assistant\","
                + message + "},\"done\":true,\"done_reason\":\"stop\",\"prompt_eval_count\":5,\"eval_count\":3}";
    }

    public static class OnlyTheTurn implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.agent.active-memory.enabled", "false",
                    "qlawkus.agent.transcript-archive.enabled", "false",
                    "qlawkus.agent.semantic-extractor.enabled", "false",
                    "qlawkus.skills.extractor.enabled", "false");
        }
    }
}
