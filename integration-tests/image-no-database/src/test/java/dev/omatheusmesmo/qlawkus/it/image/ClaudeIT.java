package dev.omatheusmesmo.qlawkus.it.image;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import io.quarkus.test.junit.QuarkusIntegrationTest;
import io.restassured.specification.RequestSpecification;

/**
 * The published image talks to Claude when the kind is chosen at run time, with no other key. In a native image this
 * also proves that the client, its JSON types and the check for the optional module survive the build. No Ollama runs here,
 * so the turns also show that the agent answers at once when the memory has no embedding model.
 */
@QuarkusIntegrationTest
@QuarkusTestResource(value = ClaudeIT.ClaudeFixture.class, restrictToAnnotatedClass = true)
class ClaudeIT {

    private static final List<Call> CALLS = new CopyOnWriteArrayList<>();

    @BeforeEach
    void forgetCalls() {
        CALLS.clear();
    }

    @Test
    void answersATurnThatCallsATool() {
        owner().body(Map.of("message", "Which reminders do I have?")).post("/api/chat/sync").then()
                .statusCode(200).body(containsString("No reminders, says the fixture."));

        List<Call> turn = CALLS.stream().filter(call -> call.body().contains("Which reminders do I have?")).toList();
        assertTrue(turn.size() >= 2, "one call asks for the tool and one carries its result: " + turn.size());
        assertEquals("fixture-key", turn.getFirst().key());
        assertTrue(turn.getFirst().body().contains("claude-sonnet-5-6"), turn.getFirst().body());
        assertTrue(turn.stream().anyMatch(call -> call.body().contains("tool_result")));
    }

    @Test
    void streamsATurn() {
        owner().accept("text/event-stream").body(Map.of("message", "Say hello")).post("/api/chat").then()
                .statusCode(200).body(containsString("streamed"));
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test").contentType("application/json");
    }

    record Call(String key, String body) {
    }

    public static class ClaudeFixture implements QuarkusTestResourceLifecycleManager {

        private static final String TOOL_CALL = """
                {"id":"msg_1","type":"message","role":"assistant","model":"claude-sonnet-5-6",
                 "content":[{"type":"tool_use","id":"tu_1","name":"listScheduledTasks","input":{}}],
                 "stop_reason":"tool_use","usage":{"input_tokens":20,"output_tokens":5}}
                """;
        private static final String TEXT = """
                {"id":"msg_2","type":"message","role":"assistant","model":"claude-sonnet-5-6",
                 "content":[{"type":"text","text":"No reminders, says the fixture."}],
                 "stop_reason":"end_turn","usage":{"input_tokens":30,"output_tokens":6}}
                """;
        private static final String STREAM = """
                event: message_start
                data: {"type":"message_start","message":{"id":"msg_3","type":"message","role":"assistant","model":"claude-sonnet-5-6","usage":{"input_tokens":20,"output_tokens":0}}}

                event: content_block_start
                data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}

                event: content_block_delta
                data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"streamed"}}

                event: content_block_stop
                data: {"type":"content_block_stop","index":0}

                event: message_delta
                data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":4}}

                event: message_stop
                data: {"type":"message_stop"}

                """;

        private HttpServer server;

        @Override
        public Map<String, String> start() {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            } catch (IOException failure) {
                throw new IllegalStateException("Cannot start the Claude fixture", failure);
            }
            server.createContext("/v1/messages", ClaudeFixture::answer);
            server.start();
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/";
            return Map.of("LLM_KIND", "anthropic", "LLM_API_KEY", "fixture-key", "LLM_BASE_URL", url);
        }

        private static void answer(HttpExchange exchange) throws IOException {
            try (exchange) {
                String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                CALLS.add(new Call(exchange.getRequestHeaders().getFirst("x-api-key"), request));
                boolean streamed = request.replace(" ", "").contains("\"stream\":true");
                boolean asksForTool = request.contains("Which reminders do I have?") && request.contains("listScheduledTasks")
                        && !request.contains("tool_result");
                String answer = streamed ? STREAM : asksForTool ? TOOL_CALL : TEXT;
                byte[] body = answer.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", streamed ? "text/event-stream" : "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        }

        @Override
        public void stop() {
            if (server != null) {
                server.stop(0);
            }
        }
    }
}
