package dev.omatheusmesmo.qlawkus.tools.webfetch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import dev.omatheusmesmo.qlawkus.egress.EgressLedger;
import dev.omatheusmesmo.qlawkus.egress.EgressRefusedException;
import io.vertx.core.Vertx;

/** With the list enforced, a page is read from a listed host only, and so is every page it redirects to. */
class ListedHostsTest {

    private static final String LISTED = "listed.example.com";

    private static final String OTHER = "other.example.com";

    private final Vertx vertx = Vertx.vertx();

    private final EgressLedger ledger = PinnedConnectionTest.ledger();

    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());

    private final List<String> resolved = new ArrayList<>();

    private HttpServer server;

    private int port;

    private PageFetcher fetcher;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        port = server.getAddress().getPort();
        server.createContext("/", exchange -> {
            asked.add(exchange.getRequestHeaders().getFirst("Host"));
            String to = switch (exchange.getRequestURI().getPath()) {
                case "/leave" -> OTHER;
                case "/stay" -> LISTED;
                default -> null;
            };
            byte[] body = "page".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/plain");
            if (to != null) {
                exchange.getResponseHeaders().set("Location", "http://" + to + ":" + port + "/page");
            }
            exchange.sendResponseHeaders(to == null ? 200 : 302, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        FetchPolicy loopback = new FetchPolicy(List.of(), true) {
            @Override
            public InetAddress[] resolve(URI uri) {
                resolved.add(uri.getHost());
                return new InetAddress[] { InetAddress.getLoopbackAddress() };
            }
        };
        fetcher = new PageFetcher(new PinnedConnectionTest.StubConfig(), loopback, vertx, PinnedConnectionTest.gate(ledger,
                "qlawkus.egress.mode", "enforce", "qlawkus.egress.allow", LISTED + ":" + port));
    }

    @AfterEach
    void stop() {
        server.stop(0);
        vertx.close();
    }

    @Test
    void aListedHostIsReadAndMayRedirectToItself() {
        assertEquals("page", new String(fetcher.fetch(address(LISTED, "/stay")).body(), StandardCharsets.UTF_8));
        assertEquals(List.of(LISTED + ":" + port, LISTED + ":" + port), asked);
    }

    @Test
    void anotherHostIsNeitherAskedNorLookedUp() {
        EgressRefusedException refused = assertThrows(EgressRefusedException.class,
                () -> fetcher.fetch(address(OTHER, "/page")));

        assertTrue(refused.getMessage().contains(OTHER), refused.getMessage());
        assertEquals(List.of(), asked);
        assertEquals(List.of(), resolved, "a name lookup already tells the name to someone else");
        assertEquals(List.of(OTHER), ledger.refused().stream().map(EgressLedger.Destination::host).toList());
    }

    @Test
    void aRedirectToAnotherHostIsNotFollowed() {
        assertThrows(EgressRefusedException.class, () -> fetcher.fetch(address(LISTED, "/leave")));

        assertEquals(List.of(LISTED + ":" + port), asked);
        assertEquals(List.of(LISTED), resolved);
    }

    private URI address(String host, String path) {
        return URI.create("http://" + host + ":" + port + path);
    }
}
