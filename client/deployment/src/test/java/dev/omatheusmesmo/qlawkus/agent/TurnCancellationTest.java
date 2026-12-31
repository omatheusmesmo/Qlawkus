package dev.omatheusmesmo.qlawkus.agent;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.mutiny.helpers.test.AssertSubscriber;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cancelling a turn by its id stops it while a tool is in flight: no model round or tool starts after
 * the cancel, the stream ends with a {@link AgentEvent.Cancelled} instead of a failure, and the next
 * message of the same conversation reaches the provider without a tool request that has no result.
 */
@QuarkusTest
@ConnectWireMock
class TurnCancellationTest {

    private static final String SCENARIO = "two-tools";
    private static final String AFTER_FIRST_TOOL = "after-first-tool";
    private static final String AFTER_SECOND_TOOL = "after-second-tool";

    @Inject
    AgentStream stream;

    @Inject
    TurnRegistry turns;

    WireMock wiremock;

    @BeforeEach
    void reset() {
        wiremock.resetMappings();
        wiremock.resetScenarios();
        CancellationProbeTool.EVENTS.clear();
        wiremock.register(post(urlEqualTo("/api/embed")).willReturn(WireMock.okJson(embedJson())));
        wiremock.register(post(urlEqualTo("/v1/embeddings")).willReturn(WireMock.okJson(openAiEmbeddingJson())));
        wiremock.register(post(urlEqualTo("/api/chat")).atPriority(10)
                .willReturn(aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(textNdjson("unrelated"))));
    }

    private void script(String token) {
        String scenario = SCENARIO + token;
        wiremock.register(post(urlEqualTo("/api/chat")).atPriority(5).inScenario(scenario)
                .whenScenarioStateIs(STARTED).withRequestBody(WireMock.containing(token))
                .willReturn(aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(toolCallNdjson("probeStep", "{\"step\":\"first\"}")))
                .willSetStateTo(AFTER_FIRST_TOOL));
        wiremock.register(post(urlEqualTo("/api/chat")).atPriority(5).inScenario(scenario)
                .whenScenarioStateIs(AFTER_FIRST_TOOL).withRequestBody(WireMock.containing(token))
                .willReturn(aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(toolCallNdjson("probeStep", "{\"step\":\"second\"}")))
                .willSetStateTo(AFTER_SECOND_TOOL));
        wiremock.register(post(urlEqualTo("/api/chat")).atPriority(5).inScenario(scenario)
                .whenScenarioStateIs(AFTER_SECOND_TOOL).withRequestBody(WireMock.containing(token))
                .willReturn(aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(textNdjson("finished"))));
    }

    @AfterEach
    void releaseGate() {
        CountDownLatch held = CancellationProbeTool.gate;
        CancellationProbeTool.gate = null;
        if (held != null) {
            held.countDown();
        }
    }

    @Test
    void cancellingByIdStopsTheTurnAndEndsTheStreamAsCancelled() throws InterruptedException {
        String conversation = "cancel-" + UUID.randomUUID();
        String turnId = UUID.randomUUID().toString();
        String token = "probe-" + UUID.randomUUID();
        script(token);
        CancellationProbeTool.heldStep = "first";
        CancellationProbeTool.gate = new CountDownLatch(1);
        AssertSubscriber<AgentEvent> subscriber = start(conversation, turnId, token);
        awaitEvent("start:first");
        int chatBeforeCancel = chatCalls(token);
        assertEquals(1, chatBeforeCancel, "the round that asked for the first tool");
        int eventsBeforeCancel = CancellationProbeTool.EVENTS.size();

        assertTrue(turns.cancel(turnId), "a running turn is found by its id");
        CancellationProbeTool.gate.countDown();
        Thread.sleep(3_000);

        subscriber.awaitCompletion();
        List<AgentEvent> items = subscriber.getItems();
        assertInstanceOf(AgentEvent.Cancelled.class, items.get(items.size() - 1), items.toString());
        assertFalse(items.stream().anyMatch(AgentEvent.Done.class::isInstance), items.toString());
        assertEquals(0, chatCalls(token) - chatBeforeCancel, "no model round starts after the cancel");
        assertFalse(CancellationProbeTool.EVENTS.stream().skip(eventsBeforeCancel).anyMatch(e -> e.startsWith("start:")),
                CancellationProbeTool.EVENTS.toString());
        assertFalse(turns.cancel(turnId), "a finished turn is no longer known");
    }

    @Test
    void anUnknownTurnIsNotCancelled() {
        assertFalse(turns.cancel("no-such-turn"));
    }

    @Test
    void theNextMessageOfTheConversationHasNoToolRequestWithoutItsResult() throws Exception {
        String conversation = "cancel-" + UUID.randomUUID();
        String turnId = UUID.randomUUID().toString();
        String token = "probe-" + UUID.randomUUID();
        script(token);
        CancellationProbeTool.heldStep = "first";
        CancellationProbeTool.gate = new CountDownLatch(1);
        AssertSubscriber<AgentEvent> subscriber = start(conversation, turnId, token);
        awaitEvent("start:first");
        turns.cancel(turnId);
        CancellationProbeTool.gate.countDown();
        subscriber.awaitCompletion();
        Thread.sleep(1_000);

        wiremock.resetRequests();
        String second = "next-" + UUID.randomUUID();
        wiremock.register(post(urlEqualTo("/api/chat")).atPriority(1).withRequestBody(WireMock.containing(second))
                .willReturn(aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(textNdjson("recovered"))));
        AssertSubscriber<AgentEvent> next = stream.stream(conversation, "and now something else " + second)
                .subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE));
        next.awaitCompletion();

        assertInstanceOf(AgentEvent.Done.class, next.getItems().get(next.getItems().size() - 1));
        List<LoggedRequest> requests = wiremock.find(postRequestedFor(urlEqualTo("/api/chat")));
        JsonNode messages = JsonMapper.builder().build().readTree(requests.get(0).getBodyAsString()).path("messages");
        boolean sawToolRequest = false;
        for (int i = 0; i < messages.size(); i++) {
            if ("assistant".equals(messages.get(i).path("role").asString()) && messages.get(i).has("tool_calls")) {
                sawToolRequest = true;
                assertTrue(i + 1 < messages.size() && "tool".equals(messages.get(i + 1).path("role").asString()),
                        "a tool request without its result at message " + i + ": " + messages);
            }
        }
        assertTrue(sawToolRequest, "the cancelled turn left its tool request in the conversation: " + messages);
    }

    @Test
    void theCancelEndpointStopsARunningTurn() throws Exception {
        String conversation = "cancel-" + UUID.randomUUID();
        String turnId = UUID.randomUUID().toString();
        String token = "probe-" + UUID.randomUUID();
        script(token);
        CancellationProbeTool.heldStep = "first";
        CancellationProbeTool.gate = new CountDownLatch(1);
        AssertSubscriber<AgentEvent> subscriber = start(conversation, turnId, token);
        awaitEvent("start:first");

        given().auth().basic("qlawkus", "qlawkus-test")
                .when().post("/api/chat/turns/" + turnId + "/cancel")
                .then().statusCode(204);
        CancellationProbeTool.gate.countDown();
        subscriber.awaitCompletion();

        assertInstanceOf(AgentEvent.Cancelled.class, subscriber.getItems().get(subscriber.getItems().size() - 1));
    }

    @Test
    void theCancelEndpointRefusesAnUnknownTurnAndAnUnauthenticatedCall() {
        given().auth().basic("qlawkus", "qlawkus-test")
                .when().post("/api/chat/turns/no-such-turn/cancel")
                .then().statusCode(404);
        given().when().post("/api/chat/turns/no-such-turn/cancel").then().statusCode(401);
    }

    /**
     * Subscribes from another thread. When the model answers before the client has registered its callback, the first tool
     * runs on the thread that subscribed, and here that one has to stay free to cancel the turn.
     */
    private AssertSubscriber<AgentEvent> start(String conversation, String turnId, String token) {
        AgentDeliveryContext.Snapshot origin = new AgentDeliveryContext.Snapshot(conversation, "rest", null, "owner");
        return stream.stream(conversation, "run the two step probe " + token, origin, turnId)
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE));
    }

    private void awaitEvent(String event) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 20_000;
        while (!CancellationProbeTool.EVENTS.contains(event) && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
    }

    /** Only the calls of the turn that carries {@code token}: the extractors of an earlier test may still be running. */
    private int chatCalls(String token) {
        return wiremock.find(postRequestedFor(urlEqualTo("/api/chat")).withRequestBody(WireMock.containing(token))).size();
    }

    private static String toolCallNdjson(String toolName, String argumentsJson) {
        String ts = "2026-04-25T00:00:00Z";
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + ts + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"" + toolName + "\",\"arguments\":"
                + argumentsJson + "}}]},\"done\":false}\n"
                + "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + ts
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,\"done_reason\":\"stop\","
                + "\"prompt_eval_count\":5,\"eval_count\":3}\n";
    }

    private static String textNdjson(String text) {
        String ts = "2026-04-25T00:00:01Z";
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + ts + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"" + text + "\"},\"done\":false}\n"
                + "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + ts
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,\"done_reason\":\"stop\","
                + "\"prompt_eval_count\":9,\"eval_count\":4}\n";
    }

    private static String embedJson() {
        return "{\"model\":\"nomic-embed-text\",\"embeddings\":[" + vector(768) + "],\"total_duration\":0}";
    }

    private static String openAiEmbeddingJson() {
        return "{\"data\":[{\"embedding\":" + vector(1024)
                + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}";
    }

    private static String vector(int size) {
        StringBuilder embedding = new StringBuilder("[");
        for (int i = 0; i < size; i++) {
            if (i > 0) {
                embedding.append(",");
            }
            embedding.append("0.01");
        }
        return embedding.append("]").toString();
    }
}
