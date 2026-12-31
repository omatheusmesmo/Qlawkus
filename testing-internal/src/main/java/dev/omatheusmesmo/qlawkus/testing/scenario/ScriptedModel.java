package dev.omatheusmesmo.qlawkus.testing.scenario;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * An OpenAI compatible provider on loopback that answers every chat with one sentence, or with what a test scripted in
 * its {@link RequestLog}, so no key is needed.
 */
public class ScriptedModel implements QuarkusTestResourceLifecycleManager {

    private static final int DIMENSION = 1536;
    private static final JsonMapper JSON = JsonMapper.shared();

    private HttpServer server;
    private RequestLog requests;

    @Override
    public Map<String, String> start() {
        requests = new RequestLog();
        try {
            Path home = Files.createTempDirectory(Path.of("target"), "scripted-model-");
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", this::answer);
            server.start();
            String url = "http://localhost:" + server.getAddress().getPort() + "/v1";
            return Map.of(
                    "LLM_KIND", "openai",
                    "LLM_API_KEY", "scripted",
                    "LLM_BASE_URL", url,
                    "LLM_EMBEDDING_BASE_URL", url,
                    "qlawkus.agent.facts.root", home.resolve("facts").toString(),
                    "qlawkus.agent.episodic.root", home.resolve("journals").toString(),
                    "qlawkus.agent.working-memory.root", home.resolve("working-memory").toString(),
                    "qlawkus.agent.state.root", home.resolve("state").toString(),
                    "qlawkus.skills.roots", home.resolve("skills").toString(),
                    "qlawkus.secrets.keystore-path", home.resolve("secrets.p12").toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void inject(TestInjector injector) {
        injector.injectIntoFields(requests, new TestInjector.MatchesType(RequestLog.class));
    }

    @Override
    public void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private void answer(HttpExchange exchange) throws IOException {
        JsonNode request = JSON.readTree(exchange.getRequestBody().readAllBytes());
        String reply;
        if (exchange.getRequestURI().getPath().endsWith("/embeddings")) {
            reply = embeddings(request);
        } else {
            requests.add(request.toString());
            reply = chat(request);
        }
        byte[] body = reply.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private String chat(JsonNode request) {
        ObjectNode message = JSON.createObjectNode().put("role", "assistant");
        Optional<RequestLog.Answer> answer = request.path("tools").isEmpty() ? Optional.empty() : requests.next();
        String finish = switch (answer.orElse(new RequestLog.Answer.Say("Scripted reply."))) {
            case RequestLog.Answer.Call call -> {
                message.putNull("content");
                message.putArray("tool_calls").addObject()
                        .put("id", "call-" + requests.bodies().size()).put("type", "function")
                        .putObject("function").put("name", call.tool()).put("arguments", call.arguments());
                yield "tool_calls";
            }
            case RequestLog.Answer.Say say -> {
                message.put("content", say.text());
                yield "stop";
            }
        };
        ObjectNode reply = JSON.createObjectNode().put("id", "scripted").put("object", "chat.completion")
                .put("created", 0).put("model", "scripted");
        reply.putArray("choices").addObject().put("index", 0)
                .put("finish_reason", finish).set("message", message);
        reply.putObject("usage").put("prompt_tokens", 1).put("completion_tokens", 1).put("total_tokens", 2);
        return reply.toString();
    }

    private static String embeddings(JsonNode request) {
        String vector = Collections.nCopies(DIMENSION, "0.1").stream().collect(Collectors.joining(",", "[", "]"));
        ObjectNode reply = JSON.createObjectNode().put("object", "list").put("model", "scripted");
        ArrayNode data = reply.putArray("data");
        int inputs = request.path("input").isArray() ? request.path("input").size() : 1;
        for (int i = 0; i < inputs; i++) {
            data.addObject().put("object", "embedding").put("index", i).set("embedding", JSON.readTree(vector));
        }
        reply.putObject("usage").put("prompt_tokens", 1).put("total_tokens", 1);
        return reply.toString();
    }
}
