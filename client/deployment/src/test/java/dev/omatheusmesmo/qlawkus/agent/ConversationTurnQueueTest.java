package dev.omatheusmesmo.qlawkus.agent;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import io.smallrye.mutiny.subscription.Cancellable;

/**
 * Pins that a message sent while the agent is still answering on a conversation waits for that turn
 * instead of racing it on the same memory, on the REST sync path and on the streamed path the console uses.
 */
@QuarkusTest
@ConnectWireMock
@Timeout(60)
class ConversationTurnQueueTest {

    private static final String TS = "2026-04-25T00:00:00Z";
    private static final int FIRST_TURN_MILLIS = 2500;

    WireMock wiremock;

    @Inject
    AgentStream agentStream;

    @Inject
    ConversationTurnGate gate;

    @Test
    void aSyncMessageWaitsForTheTurnAheadAndTheNextTurnRemembersBoth() throws Exception {
        String id = UUID.randomUUID().toString();
        stubSlowFirstTurn(id);

        CompletableFuture<Long> first = CompletableFuture.supplyAsync(() -> sync("Q1-" + id).finishedAt());
        Thread.sleep(700);
        long secondStarted = System.currentTimeMillis();
        CompletableFuture<Long> second = CompletableFuture.supplyAsync(() -> sync("Q2-" + id).finishedAt());

        long secondFinished = second.get();
        long firstFinished = first.get();

        assertTrue(secondFinished >= firstFinished, "the second turn finished before the first one");
        assertTrue(secondFinished - secondStarted >= FIRST_TURN_MILLIS - 1000,
                "the second turn answered in " + (secondFinished - secondStarted) + " ms without waiting");
        sync("Q3-" + id);
        assertRemembersBoth(id);
    }

    @Test
    void aStreamedMessageWaitsForTheTurnAheadAndTheNextTurnRemembersBoth() throws Exception {
        String id = UUID.randomUUID().toString();
        String conversation = "queue-" + id;
        stubSlowFirstTurn(id);

        CompletableFuture<Long> first = streamed(conversation, "Q1-" + id);
        Thread.sleep(700);
        long secondStarted = System.currentTimeMillis();
        CompletableFuture<Long> second = streamed(conversation, "Q2-" + id);

        long secondFinished = second.get();
        long firstFinished = first.get();

        assertTrue(secondFinished >= firstFinished, "the second turn finished before the first one");
        assertTrue(secondFinished - secondStarted >= FIRST_TURN_MILLIS - 1000,
                "the second turn answered in " + (secondFinished - secondStarted) + " ms without waiting");
        streamed(conversation, "Q3-" + id).get(30, TimeUnit.SECONDS);
        assertRemembersBoth(id);
    }

    @Test
    void aTurnThatFindsTheConversationIdleDoesNotWait() throws Exception {
        String id = UUID.randomUUID().toString();
        stubSlowFirstTurn(id);

        long started = System.currentTimeMillis();
        streamed("idle-" + id, "Q2-" + id).get(30, TimeUnit.SECONDS);

        assertTrue(System.currentTimeMillis() - started < FIRST_TURN_MILLIS, "an idle conversation must not queue");
    }

    @Test
    void aQueuedStreamThatIsCancelledBeforeItsTurnLeavesTheConversationFree() throws Exception {
        String id = UUID.randomUUID().toString();
        String conversation = "cancel-queued-" + id;
        stubSlowFirstTurn(id);
        ConversationTurnGate.Permit held = gate.acquire(conversation).await().indefinitely();

        Cancellable queued = agentStream.stream(conversation, "Q2-" + id)
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool()).subscribe().with(event -> {
                });
        Thread.sleep(300);
        queued.cancel();
        held.release();

        assertFreeSoon(conversation);
    }

    @Test
    void aStreamCancelledWhileItsTurnRunsLeavesTheConversationFree() throws Exception {
        String id = UUID.randomUUID().toString();
        String conversation = "cancel-running-" + id;
        stubSlowFirstTurn(id);

        Cancellable running = agentStream.stream(conversation, "Q1-" + id)
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool()).subscribe().with(event -> {
                });
        Thread.sleep(700);
        assertTrue(gate.busy(conversation), "the turn holds the conversation while it runs");
        running.cancel();

        assertFreeSoon(conversation);
    }

    private void assertFreeSoon(String conversation) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000;
        while (gate.busy(conversation) && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        assertFalse(gate.busy(conversation), "a cancelled stream must release the conversation");
    }

    private record Finished(long finishedAt) {
    }

    private Finished sync(String message) {
        given().auth().basic("qlawkus", "qlawkus-test")
                .contentType("application/json")
                .body("{\"message\": \"" + message + "\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(200);
        return new Finished(System.currentTimeMillis());
    }

    private CompletableFuture<Long> streamed(String conversation, String message) {
        return agentStream.stream(conversation, message).runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .collect().asList().map(events -> System.currentTimeMillis()).subscribeAsCompletionStage();
    }

    private void assertRemembersBoth(String id) {
        List<LoggedRequest> thirdTurn = wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing("Q3-" + id)));
        assertFalse(thirdTurn.isEmpty(), "the third turn reached the model");
        String history = thirdTurn.get(0).getBodyAsString();
        int q1 = history.indexOf("Q1-" + id);
        int a1 = history.indexOf("A1-" + id);
        int q2 = history.indexOf("Q2-" + id);
        int a2 = history.indexOf("A2-" + id);
        assertTrue(q1 >= 0 && a1 > q1 && q2 > a1 && a2 > q2,
                "the third turn must see Q1, A1, Q2, A2 in that order but saw " + q1 + "," + a1 + "," + q2 + "," + a2);
        assertEquals(1, history.split("Q2-" + id, -1).length - 1, "the second question appears once");
    }

    private void stubSlowFirstTurn(String id) {
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed")).willReturn(WireMock.okJson(
                "{\"model\":\"x\",\"embeddings\":[" + vector(768) + "],\"total_duration\":0}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.okJson(
                "{\"data\":[{\"embedding\":" + vector(1024) + ",\"index\":0}],"
                        + "\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(10).willReturn(reply("other")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(3)
                .withRequestBody(WireMock.containing("Q3-" + id)).willReturn(reply("A3-" + id)));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(2)
                .withRequestBody(WireMock.containing("Q2-" + id)).willReturn(reply("A2-" + id)));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(1)
                .withRequestBody(WireMock.containing("Q1-" + id))
                .withRequestBody(WireMock.notMatching("(?s).*Q2-" + id + ".*"))
                .willReturn(reply("A1-" + id).withFixedDelay(FIRST_TURN_MILLIS)));
    }

    private static ResponseDefinitionBuilder reply(String text) {
        return WireMock.aResponse().withHeader("Content-Type", "application/x-ndjson")
                .withBody("{\"model\":\"gemma4:e2b\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                        + "\"content\":\"" + text + "\"},\"done\":false}\n"
                        + "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + TS
                        + "\",\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,"
                        + "\"done_reason\":\"stop\",\"prompt_eval_count\":9,\"eval_count\":4}\n");
    }

    private static String vector(int size) {
        StringBuilder embedding = new StringBuilder("[");
        for (int i = 0; i < size; i++) {
            embedding.append(i > 0 ? "," : "").append("0.01");
        }
        return embedding.append("]").toString();
    }
}
