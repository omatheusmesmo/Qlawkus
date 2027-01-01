package dev.omatheusmesmo.qlawkus.redaction;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyPause;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomySource;
import dev.omatheusmesmo.qlawkus.model.ModelFallbackConfig;
import dev.omatheusmesmo.qlawkus.usage.SpendLimitReachedException;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import io.smallrye.faulttolerance.api.CircuitBreakerState;

/** A spending limit that is reached stops the request: no tier receives it, on any path, and the owner reads why. */
@QuarkusTest
@TestProfile(SpendLimitOnTheWireTest.OneCallPerDay.class)
@ConnectWireMock
class SpendLimitOnTheWireTest {

    private static final String LIMITS = "/api/admin/usage/limits";
    private static final String REASON = "spending limit of 0.50 USD per day is reached";

    /** Every call of the stubs costs two dollars. */
    public static class OneCallPerDay implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.openai.kind", "nvidia",
                    "quarkus.langchain4j.\"primary\".chat-model.provider", "openai",
                    "qlawkus.agent.state.root", "target/qlawkus-test/spend-state",
                    "qlawkus.cost.enabled", "true",
                    "qlawkus.cost.input-per-million", "1000000",
                    "qlawkus.cost.output-per-million", "1000000",
                    "qlawkus.cost.limit.per-day", "0.50");
        }
    }

    WireMock wiremock;

    @Inject
    ChatModel chat;

    @Inject
    StreamingChatModel streaming;

    @Inject
    AgentRunner agent;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    AutonomyPause pause;

    private ProviderStubs stubs;

    @BeforeEach
    void spendTheLimit() {
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT);
        stubs = new ProviderStubs(wiremock);
        stubs.answers(ProviderStubs.PRIMARY, "{\"role\":\"assistant\",\"content\":\"sent\"}");
        stubs.answers(ProviderStubs.SECONDARY, "{\"role\":\"assistant\",\"content\":\"sent\"}");
        stubs.ollamaAnswers("sent");
        owner().contentType(ContentType.JSON).body("{\"perDay\": 1000000}").put(LIMITS).then().statusCode(200)
                .body("source", equalTo("console")).body("chatStopped", equalTo(false));
        assertEquals("sent", chat.chat("hello"));
        owner().delete(LIMITS).then().statusCode(200).body("source", equalTo("configuration"))
                .body("chatStopped", equalTo(true)).body("backgroundStopped", equalTo(true));
        wiremock.resetRequests();
    }

    @AfterEach
    void removeStubs() {
        stubs.remove();
    }

    @Test
    void aBlockingCallIsRefusedOnceAndReachesNoTier() {
        SpendLimitReachedException refusal = assertThrows(SpendLimitReachedException.class, () -> chat.chat("hello"));

        assertTrue(refusal.getMessage().contains(REASON), refusal.getMessage());
        assertNothingSent();
    }

    @Test
    void aStreamedCallIsRefusedToo() {
        CompletableFuture<ChatResponse> answer = new CompletableFuture<>();
        streaming.chat("hello", new StreamingChatResponseHandler() {
            @Override
            public void onCompleteResponse(ChatResponse response) {
                answer.complete(response);
            }

            @Override
            public void onError(Throwable error) {
                answer.completeExceptionally(error);
            }
        });

        ExecutionException failure = assertThrows(ExecutionException.class, () -> answer.get(10, TimeUnit.SECONDS));
        assertInstanceOf(SpendLimitReachedException.class, failure.getCause());
        assertNothingSent();
    }

    @Test
    void theOwnerReadsWhyAndAnUnattendedRunFails() {
        assertTrue(agent.chat("spend-limit", "hello").contains(REASON));
        try (AgentDeliveryContext.Scope ignored = delivery.scoped("spend-limit", "discord", "42", true)) {
            assertThrows(RuntimeException.class, () -> agent.chat("spend-limit", "hello"));
        }
        assertTrue(pause.holds(AutonomySource.SCHEDULED_TASK));
        assertNothingSent();
    }

    @Test
    void onlyTheOwnerReadsAndChangesTheLimitsAndABadOneChangesNothing() {
        given().get(LIMITS).then().statusCode(401);
        given().contentType(ContentType.JSON).body("{\"perDay\": \"99\"}").put(LIMITS).then().statusCode(401);
        given().delete(LIMITS).then().statusCode(401);
        owner().contentType(ContentType.JSON).body("{\"perDay\": \"a lot\"}").put(LIMITS).then().statusCode(400)
                .body("error", containsString("a number"));
        owner().contentType(ContentType.JSON).body("{\"perDay\": \"0\"}").put(LIMITS).then().statusCode(400)
                .body("error", containsString("above zero"));
        owner().get(LIMITS).then().statusCode(200).body("source", equalTo("configuration"))
                .body("day.limit", equalTo(0.50f));
    }

    private void assertNothingSent() {
        assertEquals(List.of(), stubs.bodies(ProviderStubs.COMPLETIONS));
        assertEquals(List.of(), stubs.bodies(ProviderStubs.OLLAMA_CHAT));
        assertEquals(CircuitBreakerState.CLOSED,
                CircuitBreakerMaintenance.get().currentState(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT));
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test");
    }
}
