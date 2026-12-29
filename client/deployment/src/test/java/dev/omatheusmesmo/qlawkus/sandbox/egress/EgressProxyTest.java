package dev.omatheusmesmo.qlawkus.sandbox.egress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.vertx.core.MultiMap;
import io.vertx.core.Vertx;

class EgressProxyTest {

    private static final int MORE_THAN_AT_ONCE = 200;

    private record Received(String method, String uri, MultiMap headers, String body) {
    }

    private final Vertx vertx = Vertx.vertx();

    private final List<Received> received = new CopyOnWriteArrayList<>();

    private final List<String> tokens = new CopyOnWriteArrayList<>();

    private EgressProxy proxy;

    private int origin;

    private int port;

    @BeforeEach
    void start() {
        origin = vertx.createHttpServer().requestHandler(request -> request.body().onSuccess(body -> {
            received.add(new Received(request.method().name(), request.uri(), request.headers(), body.toString()));
            if ("/empty".equals(request.uri())) {
                request.response().setStatusCode(204).end();
            } else {
                request.response().putHeader("X-Origin", "yes").end("hello");
            }
        })).listen(0, "127.0.0.1").toCompletionStage().toCompletableFuture().join().actualPort();
        EgressAllowlist allowed = EgressAllowlist.of("a.key", List.of("allowed.example:" + origin, "inside.example:" + origin,
                "down.example:1", "missing.example:" + origin));
        proxy = new EgressProxy(allowed::allows, EgressProxyTest::resolve,
                address -> "127.0.0.2".equals(address.getHostAddress()), token -> {
                    tokens.add(token);
                    return Optional.of("conversation");
                });
        port = proxy.start();
    }

    @AfterEach
    void stop() {
        proxy.close();
        vertx.close().toCompletionStage().toCompletableFuture().join();
    }

    @Test
    void aTunnelToAListedHostCarriesBothDirections() throws Exception {
        try (Socket socket = open()) {
            send(socket, "CONNECT allowed.example:" + origin + " HTTP/1.1\r\nHost: allowed.example\r\n\r\n");
            assertTrue(head(socket).startsWith("HTTP/1.1 200"));

            send(socket, "GET /inside HTTP/1.1\r\nHost: allowed.example\r\nConnection: close\r\n\r\n");

            assertTrue(rest(socket).endsWith("hello"));
            assertEquals("/inside", received.getLast().uri());
        }
    }

    @Test
    void theRequestLineDecidesAndNotTheHostHeader() throws Exception {
        String answer = exchange("CONNECT evil.example:" + origin + " HTTP/1.1\r\nHost: allowed.example:" + origin
                + "\r\n\r\n");

        assertTrue(answer.startsWith("HTTP/1.1 403"), answer);
        assertTrue(answer.contains("evil.example") && answer.contains("Only the owner can change the list"), answer);
        assertTrue(received.isEmpty());
    }

    @Test
    void aListedHostOnAnotherPortIsRefused() throws Exception {
        assertTrue(exchange("CONNECT allowed.example:22 HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 403"));
    }

    @Test
    void aListedNameThatLeadsToThePrivateNetworkIsRefused() throws Exception {
        String tunnel = exchange("CONNECT inside.example:" + origin + " HTTP/1.1\r\n\r\n");
        String plain = exchange("GET http://inside.example:" + origin + "/ HTTP/1.1\r\nHost: inside.example\r\n\r\n");

        assertTrue(tunnel.startsWith("HTTP/1.1 403") && tunnel.contains("private address"), tunnel);
        assertTrue(plain.startsWith("HTTP/1.1 403") && plain.contains("private address"), plain);
        assertTrue(received.isEmpty());
    }

    @Test
    void aPlainRequestIsForwardedWithoutWhatIsMeantForTheProxy() throws Exception {
        String answer = exchange("POST http://allowed.example:" + origin + "/a?b=c HTTP/1.1\r\nHost: other.example\r\n"
                + "Proxy-Authorization: " + credentials("c:token") + "\r\nProxy-Connection: keep-alive\r\nX-Kept: 1\r\n"
                + "Content-Length: 4\r\n\r\nbody");

        assertTrue(answer.startsWith("HTTP/1.1 200") && answer.contains("hello"), answer);
        Received request = received.getFirst();
        assertEquals("POST /a?b=c body", request.method() + " " + request.uri() + " " + request.body());
        assertEquals("allowed.example:" + origin, request.headers().get("Host"));
        assertEquals("1", request.headers().get("X-Kept"));
        assertFalse(request.headers().contains("Proxy-Authorization") || request.headers().contains("Proxy-Connection"));
    }

    @Test
    void aRequestWithoutABodyStaysWithoutOne() throws Exception {
        String answer = exchange("GET http://allowed.example:" + origin + "/empty HTTP/1.1\r\nHost: x\r\n\r\n");

        assertTrue(answer.startsWith("HTTP/1.1 204"), answer);
        assertFalse(answer.toLowerCase(Locale.ROOT).contains("transfer-encoding"), answer);
        assertFalse(received.getFirst().headers().contains("Transfer-Encoding"));
    }

    @Test
    void aRefusalNamesTheConversationThatStartedTheCommand() throws Exception {
        exchange("CONNECT evil.example:443 HTTP/1.1\r\nProxy-Authorization: " + credentials("c:token") + "\r\n\r\n");
        exchange("CONNECT evil.example:443 HTTP/1.1\r\nProxy-Authorization: Basic %%%\r\n\r\n");
        exchange("CONNECT evil.example:443 HTTP/1.1\r\n\r\n");

        assertEquals(List.of("token"), tokens);
    }

    @Test
    void aHostThatDoesNotAnswerIsNotARefusal() throws Exception {
        assertTrue(exchange("CONNECT down.example:1 HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 502"));
        assertTrue(exchange("CONNECT missing.example:" + origin + " HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 502"));
    }

    @Test
    void whatIsNotAProxyRequestIsRefused() throws Exception {
        for (String line : List.of("GET / HTTP/1.1", "GET ftp://allowed.example/ HTTP/1.1",
                "CONNECT allowed.example HTTP/1.1")) {
            String answer = exchange(line + "\r\nHost: allowed.example\r\n\r\n");
            assertTrue(answer.startsWith("HTTP/1.1 400"), line + " got " + answer);
        }
    }

    @Test
    void everyWayOutGivesItsPlaceBack() throws Exception {
        for (int i = 0; i < MORE_THAN_AT_ONCE; i++) {
            exchange("CONNECT evil.example:443 HTTP/1.1\r\n\r\n");
            exchange("CONNECT inside.example:" + origin + " HTTP/1.1\r\n\r\n");
            exchange("GET / HTTP/1.1\r\nHost: x\r\n\r\n");
            exchange("GET http://allowed.example:" + origin + "/ HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n");
            aTunnelToAListedHostCarriesBothDirections();
        }
    }

    private static InetAddress[] resolve(String host) throws UnknownHostException {
        return switch (host) {
            case "allowed.example", "down.example" -> new InetAddress[] { InetAddress.ofLiteral("127.0.0.1") };
            case "inside.example" ->
                new InetAddress[] { InetAddress.ofLiteral("127.0.0.1"), InetAddress.ofLiteral("127.0.0.2") };
            default -> throw new UnknownHostException(host);
        };
    }

    private static String credentials(String pair) {
        return "Basic " + Base64.getEncoder().encodeToString(pair.getBytes(StandardCharsets.UTF_8));
    }

    private Socket open() throws IOException {
        Socket socket = new Socket("127.0.0.1", port);
        socket.setSoTimeout(10_000);
        return socket;
    }

    /** Sends one request and reads the answer to the end of its body. */
    private String exchange(String request) throws IOException {
        try (Socket socket = open()) {
            send(socket, request);
            String head = head(socket);
            int length = head.lines().filter(line -> line.toLowerCase(Locale.ROOT).startsWith("content-length:"))
                    .mapToInt(line -> Integer.parseInt(line.substring(line.indexOf(':') + 1).strip())).findFirst()
                    .orElse(0);
            return head + new String(socket.getInputStream().readNBytes(length), StandardCharsets.UTF_8);
        }
    }

    private static void send(Socket socket, String text) throws IOException {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.UTF_8));
        socket.getOutputStream().flush();
    }

    private static String head(Socket socket) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        while (!head.toString(StandardCharsets.UTF_8).endsWith("\r\n\r\n")) {
            int next = socket.getInputStream().read();
            if (next < 0) {
                break;
            }
            head.write(next);
        }
        return head.toString(StandardCharsets.UTF_8);
    }

    private static String rest(Socket socket) throws IOException {
        return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
}
