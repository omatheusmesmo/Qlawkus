package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import io.quarkus.test.junit.QuarkusIntegrationTest;

/**
 * The language detector in the packaged application: a native image has to hold its model file and be able to create
 * the class the file names. The first message only starts loading it, so the conversation goes on until it is loaded.
 */
@QuarkusIntegrationTest
@QuarkusTestResource(value = ReplyLanguageIT.ModelFixture.class, restrictToAnnotatedClass = true)
class ReplyLanguageIT {

    private static final String NOTE = "The owner now writes in English, and wrote in another language before.";
    private static final List<String> REQUESTS = new CopyOnWriteArrayList<>();

    @Test
    void theModelIsToldWhenTheOwnerChangesTheLanguage() {
        Awaitility.await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofSeconds(1)).until(() -> {
            say("me explica em duas frases o que é um volume");
            assertFalse(REQUESTS.getLast().contains(NOTE), REQUESTS.getLast());
            say("Can you summarize all of that?");
            return REQUESTS.getLast().contains(NOTE);
        });
    }

    private static void say(String message) {
        given().auth().preemptive().basic("qlawkus", "qlawkus-test").contentType("application/json")
                .body(Map.of("message", message))
                .post("/api/chat/sync").then().statusCode(200);
    }

    public static class ModelFixture implements QuarkusTestResourceLifecycleManager {

        private HttpServer server;

        @Override
        public Map<String, String> start() {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            } catch (IOException failure) {
                throw new IllegalStateException("Cannot start the model fixture", failure);
            }
            server.createContext("/v1/chat/completions", exchange -> {
                try (exchange) {
                    String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    if (request.contains("<turn-context>")) {
                        REQUESTS.add(request);
                    }
                    byte[] body = """
                            {"id":"1","object":"chat.completion","created":1,"model":"fixture",
                             "choices":[{"index":0,"message":{"role":"assistant","content":"Done."},"finish_reason":"stop"}],
                             "usage":{"prompt_tokens":20,"completion_tokens":5,"total_tokens":25}}
                            """.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            Path root = Path.of("target", "reply-language", UUID.randomUUID().toString()).toAbsolutePath();
            return Map.of("qlawkus.agent.state.root", root.resolve("state").toString(),
                    "qlawkus.agent.working-memory.root", root.resolve("working-memory").toString(),
                    "qlawkus.agent.facts.root", root.resolve("facts").toString(),
                    "qlawkus.agent.episodic.root", root.resolve("journal").toString(),
                    "qlawkus.workspace.root", root.resolve("workspace").toString(),
                    "qlawkus.skills.roots", root.resolve("skills").toString(),
                    "qlawkus.embedding.base-url", url,
                    "qlawkus.embedding.api-key", "fixture-key",
                    "quarkus.langchain4j.openai.\"primary\".base-url", url,
                    "quarkus.langchain4j.openai.\"primary\".api-key", "fixture-key");
        }

        @Override
        public void stop() {
            if (server != null) {
                server.stop(0);
            }
        }
    }
}
