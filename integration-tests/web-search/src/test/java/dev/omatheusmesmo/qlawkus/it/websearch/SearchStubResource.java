package dev.omatheusmesmo.qlawkus.it.websearch;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import com.sun.net.httpserver.HttpServer;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;

/**
 * A SearXNG stand-in answering {@code /search} with the snake_case JSON the real engine returns, so the
 * response DTOs and their {@code @JsonNaming} strategy are exercised by the packaged artifact.
 */
public class SearchStubResource implements QuarkusTestResourceLifecycleManager {

    static final String BODY = """
            {"query":"quarkus","number_of_results":2,"results":[
                {"title":"Quarkus","url":"https://quarkus.io/","content":"Supersonic Subatomic Java",
                 "engine":"duckduckgo","parsed_url":["https","quarkus.io","/","","",""],"published_date":null},
                {"title":"LangChain4j","url":"https://docs.langchain4j.dev/","content":"LLMs in Java",
                 "engine":"duckduckgo","parsed_url":["https","docs.langchain4j.dev","/","","",""]}],
             "answers":[],"corrections":[],"infoboxes":[],"suggestions":[],"unresponsive_engines":[]}
            """;

    private HttpServer server;

    @Override
    public Map<String, String> start() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/search", exchange -> {
            byte[] bytes = BODY.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream body = exchange.getResponseBody()) {
                body.write(bytes);
            }
        });
        server.start();
        return Map.of("qlawkus.web-search.base-url", "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @Override
    public void stop() {
        server.stop(0);
    }
}
