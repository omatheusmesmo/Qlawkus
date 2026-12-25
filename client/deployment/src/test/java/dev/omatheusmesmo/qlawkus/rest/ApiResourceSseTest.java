package dev.omatheusmesmo.qlawkus.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpClient;
import io.vertx.core.http.HttpMethod;

@QuarkusTest
@ConnectWireMock
class ApiResourceSseTest {

    WireMock wiremock;

    @TestHTTPResource
    URL url;

    @BeforeEach
    void setupStubs() {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .willReturn(WireMock.aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/x-ndjson")
                        .withBody(chatNdjsonResponse())));

        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed"))
                .willReturn(WireMock.aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(embedJsonResponse())));

        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings"))
                .willReturn(WireMock.aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(openAiEmbeddingResponse())));
    }

    @Test
    void chat_stream_returnsSseTokens() throws InterruptedException {
        Vertx vertx = Vertx.vertx();
        HttpClient client = vertx.createHttpClient();

        CountDownLatch latch = new CountDownLatch(1);
        StringBuilder collected = new StringBuilder();
        AtomicReference<Integer> statusCode = new AtomicReference<>();

        String auth = Base64.getEncoder().encodeToString("qlawkus:qlawkus-test".getBytes());

        client.request(HttpMethod.POST, url.getPort(), url.getHost(), "/api/chat")
                .onSuccess(request -> {
                    request.putHeader("Authorization", "Basic " + auth);
                    request.putHeader("Content-Type", "application/json");
                    request.putHeader("Accept", "text/event-stream");

                    request.send("{\"message\": \"What is your name?\"}")
                            .onSuccess(response -> {
                                statusCode.set(response.statusCode());
                                response.exceptionHandler(err -> latch.countDown());
                                response.handler(chunk -> collected.append(chunk.toString()));
                                response.endHandler(v -> latch.countDown());
                            })
                            .onFailure(err -> {
                                collected.append("ERROR: ").append(err.getMessage());
                                latch.countDown();
                            });
                })
                .onFailure(err -> {
                    collected.append("ERROR: ").append(err.getMessage());
                    latch.countDown();
                });

        assertTrue(latch.await(30, TimeUnit.SECONDS), "SSE stream should complete within timeout");

        client.close();
        vertx.close();

        assertEquals(200, statusCode.get(), "Should return 200 with valid auth");
        String result = collected.toString();
        assertFalse(result.isBlank(), "SSE stream should produce content");
        assertTrue(result.startsWith("event:session"), "SSE stream should start with session event. Got: " + result);
        assertTrue(result.contains("data:Qlawkus"), "SSE response should emit text tokens with data: prefix. Got: " + result);
    }

    /** A client that follows the specification drops one space after {@code data:}. */
    @Test
    void aClientOfTheSpecificationReadsEverySpaceOfTheReply() throws Exception {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .willReturn(WireMock.aResponse().withStatus(200).withHeader("Content-Type", "application/x-ndjson")
                        .withBody(token("Two") + token(" words") + token(":\n\n    indented\n ") + token("  end")
                                + chatNdjsonResponse().lines().toList().getLast() + "\n")));
        HttpRequest request = HttpRequest.newBuilder(url.toURI().resolve("/api/chat"))
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString("qlawkus:qlawkus-test".getBytes()))
                .header("Content-Type", "application/json").header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString("{\"message\": \"say it with spaces\"}")).build();

        String stream;
        try (java.net.http.HttpClient http = java.net.http.HttpClient.newHttpClient()) {
            stream = http.send(request, HttpResponse.BodyHandlers.ofString()).body();
        }

        String reply = Arrays.stream(stream.split("\n\n")).filter(event -> !event.startsWith("event:"))
                .map(event -> event.lines().filter(line -> line.startsWith("data:"))
                        .map(line -> line.substring("data:".length()))
                        .map(data -> data.startsWith(" ") ? data.substring(1) : data)
                        .collect(Collectors.joining("\n")))
                .collect(Collectors.joining());
        assertEquals("Two words:\n\n    indented\n   end", reply, stream);
    }

    private static String token(String text) {
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"2026-04-25T00:00:00Z\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"" + text.replace("\n", "\\n") + "\"},\"done\":false}\n";
    }

    private static String chatNdjsonResponse() {
        String ts = "2026-04-25T00:00:00Z";
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + ts
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"Qlawkus\"},\"done\":false}\n"
                + "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + ts
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,\"total_duration\":0,\"eval_count\":1}\n";
    }

    private static String embedJsonResponse() {
        StringBuilder embedding = new StringBuilder("[");
        for (int i = 0; i < 768; i++) {
            if (i > 0)
                embedding.append(",");
            embedding.append("0.01");
        }
        embedding.append("]");
        return "{\"model\":\"nomic-embed-text\",\"embeddings\":[" + embedding + "],\"total_duration\":0}";
    }

    private static String openAiEmbeddingResponse() {
        StringBuilder embedding = new StringBuilder("[");
        for (int i = 0; i < 1024; i++) {
            if (i > 0)
                embedding.append(",");
            embedding.append("0.01");
        }
        embedding.append("]");
        return "{\"data\":[{\"embedding\":" + embedding + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}";
    }
}
