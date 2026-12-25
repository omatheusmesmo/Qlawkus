package dev.omatheusmesmo.qlawkus.it.consolevoice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import io.quarkus.websockets.next.BasicWebSocketConnector;
import io.quarkus.websockets.next.WebSocketClientConnection;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * A browser stand-in for the voice socket: it records every JSON event in arrival order and waits for them
 * by type, so a test can assert the order events arrived in, which is the property under test. The handler
 * runs non-blocking on the connection's event loop: on the default worker pool two messages sent back to back
 * can be recorded out of order, which would make a correct server look wrong.
 */
final class VoiceClient implements AutoCloseable {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final long TIMEOUT_SECONDS = 20;
    private static final int FRAME_BYTES = 2000;

    private WebSocketClientConnection connection;
    private final BlockingQueue<JsonNode> incoming = new LinkedBlockingQueue<>();
    private final List<JsonNode> received = Collections.synchronizedList(new ArrayList<>());

    private VoiceClient() {
    }

    static VoiceClient open(BasicWebSocketConnector connector, URI base, String origin, String authorization) {
        return open(connector, base, origin, authorization, null);
    }

    static VoiceClient open(
            BasicWebSocketConnector connector,
            URI base,
            String origin,
            String authorization,
            String sessionId) {
        String path = "/console/voice/ws";
        if (sessionId != null && !sessionId.isBlank()) {
            path += "?sessionId=" + URLEncoder.encode(sessionId, StandardCharsets.UTF_8);
        }
        BasicWebSocketConnector configured = connector.baseUri(base).path(path);
        if (origin != null) {
            configured = configured.addHeader("Origin", origin);
        }
        if (authorization != null) {
            if (authorization.startsWith("Basic ") || authorization.startsWith("Bearer ")) {
                configured = configured.addHeader("Authorization", authorization);
            } else {
                configured = configured.addHeader("Cookie", authorization);
            }
        }
        VoiceClient client = new VoiceClient();
        client.connection = configured
                .executionModel(BasicWebSocketConnector.ExecutionModel.NON_BLOCKING)
                .onTextMessage((c, message) -> client.record(message))
                .connectAndAwait();
        return client;
    }

    static String session(URI base, String user, String password) {
        try {
            String body = "username=" + URLEncoder.encode(user, StandardCharsets.UTF_8)
                    + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8);
            HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
            HttpRequest request = HttpRequest.newBuilder(base.resolve("/console/login"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            return response.headers().allValues("Set-Cookie").stream()
                    .filter(header -> header.startsWith("quarkus-credential="))
                    .map(header -> {
                        int semi = header.indexOf(';');
                        return semi < 0 ? header : header.substring(0, semi);
                    })
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("No session cookie returned: " + response.statusCode()));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to sign in to console", e);
        }
    }

    static String basic(String user, String password) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    private void record(String message) {
        try {
            JsonNode event = JSON.readTree(message);
            received.add(event);
            incoming.add(event);
        } catch (Exception e) {
            throw new IllegalStateException("not a JSON voice event: " + message, e);
        }
    }

    void sendJson(String json) {
        connection.sendTextAndAwait(json);
    }

    void sendFrame(byte[] pcm) {
        connection.sendBinaryAndAwait(pcm);
    }

    void speakUtterance(int bytes) {
        sendJson("{\"type\":\"start\",\"sampleRate\":16000}");
        int sent = 0;
        while (sent < bytes) {
            int frame = Math.min(FRAME_BYTES, bytes - sent);
            sendFrame(new byte[frame]);
            sent += frame;
        }
        sendJson("{\"type\":\"utterance-end\"}");
    }

    JsonNode awaitType(String type) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (System.nanoTime() < deadline) {
            JsonNode event;
            try {
                event = incoming.poll(200, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            if (event != null && type.equals(event.path("type").asString())) {
                return event;
            }
        }
        throw new AssertionError("no '" + type + "' event within " + TIMEOUT_SECONDS + "s; seen: " + snapshot());
    }

    JsonNode awaitTypeWhere(String type, Predicate<JsonNode> matches) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (System.nanoTime() < deadline) {
            for (JsonNode event : snapshot()) {
                if (type.equals(event.path("type").asString()) && matches.test(event)) {
                    return event;
                }
            }
            sleep();
        }
        throw new AssertionError("no matching '" + type + "' event; seen: " + snapshot());
    }

    JsonNode nextEvent() {
        try {
            JsonNode event = incoming.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (event == null) {
                throw new AssertionError("no event within " + TIMEOUT_SECONDS + "s");
            }
            return event;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    List<JsonNode> snapshot() {
        synchronized (received) {
            return List.copyOf(received);
        }
    }

    boolean isOpen() {
        return connection.isOpen();
    }

    void assertAllOfTypeAbsent(String type, Predicate<JsonNode> matches) {
        for (JsonNode event : snapshot()) {
            assertTrue(!(type.equals(event.path("type").asString()) && matches.test(event)),
                    "unexpected '" + type + "' event: " + event);
        }
    }

    static void assertOrdered(List<JsonNode> events, String first, String second) {
        int a = indexOf(events, first);
        int b = indexOf(events, second);
        assertTrue(a >= 0 && b >= 0 && a < b, first + " must precede " + second + " in " + events);
    }

    static int indexOf(List<JsonNode> events, String type) {
        for (int i = 0; i < events.size(); i++) {
            if (type.equals(events.get(i).path("type").asString())) {
                return i;
            }
        }
        return -1;
    }

    static void assertCode(JsonNode event, String code) {
        assertEquals(code, event.path("code").asString(), event.toString());
    }

    private static void sleep() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        if (connection.isOpen()) {
            connection.closeAndAwait();
        }
    }
}
