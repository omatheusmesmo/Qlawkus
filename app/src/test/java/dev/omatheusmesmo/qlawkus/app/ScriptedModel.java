package dev.omatheusmesmo.qlawkus.app;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** An OpenAI compatible provider on loopback that answers every chat with one sentence, so no key is needed. */
public class ScriptedModel implements QuarkusTestResourceLifecycleManager {

    private static final int DIMENSION = 1536;
    private static final JsonMapper JSON = JsonMapper.shared();

    private HttpServer server;
    private RequestLog requests;

    @Override
    public Map<String, String> start() {
        requests = new RequestLog();
        try {
            Path home = Files.createTempDirectory(Path.of("target"), "fixed-prompt-");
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
            reply = """
                    {"id":"scripted","object":"chat.completion","created":0,"model":"scripted",
                     "choices":[{"index":0,"finish_reason":"stop",
                                 "message":{"role":"assistant","content":"Scripted reply."}}],
                     "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}""";
        }
        byte[] body = reply.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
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
