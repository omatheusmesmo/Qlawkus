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
import java.util.Set;
import java.util.UUID;
import java.util.stream.StreamSupport;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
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
import dev.omatheusmesmo.qlawkus.approval.ApprovalPolicy;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * With {@code qlawkus.agent.toolkits.enabled} a rarely used tool is left out of the request until the model opens
 * its toolkit, and works from the next round of the same turn, for the console and for a messaging turn.
 */
@QuarkusTest
@ConnectWireMock
@TestProfile(ToolkitsTest.ToolkitsEnabled.class)
class ToolkitsTest {

    private static final String OPENER = "openToolkit";
    private static final String KITTED = "readRareThing";
    private static final String EVERYDAY = "runCommand";
    private static final String RARE_RESULT = "the rare result";

    private static final ChatMessage OPENED_RARE = ToolExecutionResultMessage.from("1", OPENER,
            "Opened toolkit: rare");
    private static final PermissionService.Actor ADMIN = PermissionService.Actor.admin("test");
    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot(null, null, null);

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
    PermissionService permissions;

    @Inject
    ApprovalPolicy approvals;

    private final String token = "kits-" + UUID.randomUUID();

    @BeforeEach
    void theModelOpensAToolkitAndCallsItsTool() {
        wiremock.resetMappings();
        wiremock.resetScenarios();
        round("Started", "opened", reply(OPENER, "{\"toolkit\":\"rare\"}"));
        round("opened", "called", reply(KITTED, "{\"name\":\"thing\"}"));
        round("called", "called", reply(null, null));
    }

    @Test
    void aSyncTurnOpensAToolkitAndRunsItsTool() {
        assertEquals("done", service.chatSync("kits-" + UUID.randomUUID(), token));

        assertTheToolkitOpenedInTheTurn();
    }

    @Test
    void aStreamedTurnOpensAToolkitAndRunsItsTool() {
        assertFalse(service.chatEvents("kits-" + UUID.randomUUID(), token)
                .collect().asList().await().atMost(Duration.ofSeconds(30)).isEmpty());

        assertTheToolkitOpenedInTheTurn();
    }

    @Test
    void aMessagingTurnOpensAToolkitAndRunsItsTool() {
        assertEquals("done", runner.chat("kits-" + UUID.randomUUID(), token));

        assertTheToolkitOpenedInTheTurn();
    }

    @Test
    void theToolkitStaysOpenInTheNextTurnOfTheConversationAndClosedInAnother() {
        String conversation = "kits-" + UUID.randomUUID();
        service.chatSync(conversation, token);
        service.chatSync(conversation, token + " again");
        service.chatSync("kits-" + UUID.randomUUID(), token + " elsewhere");

        List<JsonNode> requests = requests();
        assertTrue(names(containing(requests, token + " again")).contains(KITTED));
        assertFalse(names(containing(requests, token + " elsewhere")).contains(KITTED));
    }

    @Test
    void aDeniedToolkitIsNeitherNamedNorOpened() {
        permissions.setTool(KITTED, "deny", ADMIN, ORIGIN);
        try {
            assertFalse(offered("kits", OPENED_RARE).stream().anyMatch(tool -> KITTED.equals(tool.name())
                    || tool.name().equals(OPENER) && tool.description().contains("rare (")));
        } finally {
            permissions.reset(ADMIN, ORIGIN);
        }
    }

    @Test
    void aToolOfAnOpenToolkitStillWaitsForTheOwner() {
        permissions.setTool(KITTED, "ask", ADMIN, ORIGIN);
        delivery.set("kits-ask", null, null);
        try {
            assertTrue(approvals.requires(KITTED));
            String answer = provider.provideTools(request("kits-ask", OPENED_RARE)).tools().entrySet().stream()
                    .filter(tool -> KITTED.equals(tool.getKey().name())).findFirst().orElseThrow().getValue()
                    .execute(ToolExecutionRequest.builder().id("1").name(KITTED).arguments("{\"name\":\"thing\"}")
                            .build(), "kits-ask");
            assertFalse(answer.contains(RARE_RESULT), answer);
        } finally {
            delivery.clear();
            permissions.reset(ADMIN, ORIGIN);
        }
    }

    @Test
    void aCrewWorkerKeepsTheFixedToolsOfItsGrant() {
        String worker = ConversationId.CREW_PREFIX + "0123456789abcdef-reader";
        List<String> names = offered(worker).stream().map(ToolSpecification::name).toList();
        assertTrue(names.contains(KITTED), names.toString());
        assertFalse(names.contains(OPENER), names.toString());

        assertTrue(provider.isDynamic());
        delivery.set(worker, null, null);
        try {
            assertFalse(provider.isDynamic());
        } finally {
            delivery.clear();
        }
    }

    private Set<ToolSpecification> offered(String conversation, ChatMessage... messages) {
        return provider.provideTools(request(conversation, messages)).tools().keySet();
    }

    private static ToolProviderRequest request(String conversation, ChatMessage... messages) {
        return ToolProviderRequest.builder()
                .invocationContext(InvocationContext.builder().chatMemoryId(conversation).build())
                .userMessage(UserMessage.from("hello")).messages(List.of(messages)).build();
    }

    private void assertTheToolkitOpenedInTheTurn() {
        List<JsonNode> rounds = requests();
        assertEquals(3, rounds.size());

        List<String> first = names(rounds.getFirst());
        assertTrue(first.contains(OPENER), first.toString());
        assertTrue(first.contains(EVERYDAY), first.toString());
        assertFalse(first.contains(KITTED), first.toString());
        assertTrue(descriptionOf(rounds.getFirst(), OPENER).contains("rare ("));

        List<String> second = names(rounds.get(1));
        assertEquals(first, second.subList(0, first.size()), "the tools already sent keep their place");
        assertTrue(second.contains(KITTED), second.toString());

        JsonNode result = rounds.get(2).path("messages").valueStream().toList().getLast();
        assertEquals("tool", result.path("role").asString());
        assertTrue(result.path("content").asString().contains(RARE_RESULT), result.toString());
    }

    private List<JsonNode> requests() {
        return wiremock.find(postRequestedFor(urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing(token)).withRequestBody(matchingJsonPath("$.tools[0]"))).stream()
                .map(request -> JsonMapper.shared().readTree(request.getBodyAsString()))
                .sorted(Comparator.comparingInt(body -> body.path("messages").size())).toList();
    }

    private static JsonNode containing(List<JsonNode> requests, String text) {
        return requests.stream().filter(body -> body.path("messages").toString().contains(text)).findFirst().orElseThrow();
    }

    private static List<String> names(JsonNode body) {
        return StreamSupport.stream(body.path("tools").spliterator(), false)
                .map(tool -> tool.at("/function/name").asString()).toList();
    }

    private static String descriptionOf(JsonNode body, String name) {
        return StreamSupport.stream(body.path("tools").spliterator(), false)
                .filter(tool -> name.equals(tool.at("/function/name").asString()))
                .map(tool -> tool.at("/function/description").asString()).findFirst().orElse("");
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

    /** The client has no toolkit of its own. */
    @QlawTool
    @Toolkit(name = "rare", description = "read a rare thing")
    @ApplicationScoped
    public static class RareTools {

        @Tool("Read a rare thing")
        public String readRareThing(@P("Its name") String name) {
            return RARE_RESULT + " of " + name;
        }
    }

    public static class ToolkitsEnabled implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.agent.toolkits.enabled", "true",
                    "qlawkus.agent.active-memory.enabled", "false",
                    "qlawkus.agent.transcript-archive.enabled", "false",
                    "qlawkus.agent.semantic-extractor.enabled", "false",
                    "qlawkus.skills.extractor.enabled", "false");
        }
    }
}
