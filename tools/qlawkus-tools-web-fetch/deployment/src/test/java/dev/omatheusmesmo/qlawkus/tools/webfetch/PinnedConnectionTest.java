package dev.omatheusmesmo.qlawkus.tools.webfetch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import dev.omatheusmesmo.qlawkus.egress.AgentEgressConfig;
import dev.omatheusmesmo.qlawkus.egress.EgressEndpoints;
import dev.omatheusmesmo.qlawkus.egress.EgressGate;
import dev.omatheusmesmo.qlawkus.egress.EgressLedger;
import dev.omatheusmesmo.qlawkus.egress.EgressPolicy;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.smallrye.config.SmallRyeConfigBuilder;
import io.vertx.core.Vertx;

/**
 * The address {@link FetchPolicy} validated is the one the connection uses. {@code rebind.test} resolves
 * nowhere, so a client that looked the name up again would fail to connect; the policy here vouches for
 * the loopback test server instead, and the page can only arrive through that vouched address.
 */
class PinnedConnectionTest {

    private static final String HOST = "rebind.test";

    private static HttpServer server;
    private static Vertx vertx;
    private static final AtomicReference<String> hostHeader = new AtomicReference<>();

    @BeforeAll
    static void start() throws IOException {
        vertx = Vertx.vertx();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            hostHeader.set(exchange.getRequestHeaders().getFirst("Host"));
            byte[] body = "pinned".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterAll
    static void stop() {
        server.stop(0);
        vertx.close();
    }

    @Test
    void theConnectionGoesToTheValidatedAddressWithoutLookingTheNameUpAgain() {
        EgressLedger ledger = ledger();
        PageFetcher fetcher = new PageFetcher(new StubConfig(), vouchingForLoopback(), vertx, gate(ledger));
        URI uri = URI.create("http://" + HOST + ":" + server.getAddress().getPort() + "/page");

        PageFetcher.Page page = fetcher.fetch(uri);

        assertEquals("pinned", new String(page.body(), StandardCharsets.UTF_8));
        assertEquals(HOST + ":" + server.getAddress().getPort(), hostHeader.get());
        assertEquals(List.of(HOST), ledger.destinations().stream().map(EgressLedger.Destination::host).toList());
    }

    @Test
    void aNameTheSystemCannotResolveStillFailsWhenThePolicyDoesNotVouchForIt() {
        FetchPolicy unresolvable = new FetchPolicy(List.of(), true);
        EgressLedger ledger = ledger();
        PageFetcher fetcher = new PageFetcher(new StubConfig(), unresolvable, vertx, gate(ledger));

        FetchFailure failure = assertThrows(FetchFailure.class,
                () -> fetcher.fetch(URI.create("http://" + HOST + "/page")));

        assertTrue(failure.getMessage().contains("Could not resolve"));
        assertEquals(List.of(), ledger.destinations(), "nothing left the agent");
    }

    static EgressLedger ledger() {
        return new EgressLedger(egress(), AgentMeters.disabled());
    }

    /** A gate for {@code settings}, given as keys and values, that knows no address of its own. */
    static EgressGate gate(EgressLedger ledger, String... settings) {
        return new EgressGate(new EgressPolicy(egress(settings), List.<EgressEndpoints> of()), ledger);
    }

    private static AgentEgressConfig egress(String... settings) {
        SmallRyeConfigBuilder values = new SmallRyeConfigBuilder().withMapping(AgentEgressConfig.class);
        for (int i = 0; i < settings.length; i += 2) {
            values.withDefaultValue(settings[i], settings[i + 1]);
        }
        return values.build().getConfigMapping(AgentEgressConfig.class);
    }

    private static FetchPolicy vouchingForLoopback() {
        return new FetchPolicy(List.of(), true) {
            @Override
            public InetAddress[] resolve(URI uri) {
                return new InetAddress[] { InetAddress.getLoopbackAddress() };
            }
        };
    }

    static final class StubConfig implements WebFetchConfig {

        @Override
        public boolean enabled() {
            return true;
        }

        @Override
        public Duration timeout() {
            return Duration.ofSeconds(5);
        }

        @Override
        public long maxResponseBytes() {
            return 1_048_576;
        }

        @Override
        public int maxChars() {
            return 20_000;
        }

        @Override
        public int maxRedirects() {
            return 3;
        }

        @Override
        public Optional<List<String>> blockedDomains() {
            return Optional.empty();
        }

        @Override
        public String userAgent() {
            return "test";
        }
    }
}
