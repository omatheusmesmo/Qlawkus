package dev.omatheusmesmo.qlawkus.egress;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.egress.AgentEgressConfig.Mode;
import dev.omatheusmesmo.qlawkus.egress.EgressLedger.Destination;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** Which requests of the agent leave, and what is kept about the ones that do not. */
class EgressGateTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    private final List<URI> own = new ArrayList<>(List.of(URI.create("http://model.internal:11434/v1")));

    private EgressLedger ledger;

    private EgressGate gate(Mode mode, String... allow) {
        AgentEgressConfig config = config(mode, allow);
        ledger = new EgressLedger(config, new AgentMeters(registry));
        return new EgressGate(new EgressPolicy(config, List.of(() -> own)), ledger);
    }

    static AgentEgressConfig config(Mode mode, String... allow) {
        return new AgentEgressConfig() {
            @Override
            public Mode mode() {
                return mode;
            }

            @Override
            public Optional<List<String>> allow() {
                return allow.length == 0 ? Optional.empty() : Optional.of(List.of(allow));
            }
        };
    }

    @Test
    void aHostThatIsNotListedIsRefused() {
        EgressGate gate = gate(Mode.ENFORCE, "example.com");

        EgressRefusedException refused = assertThrows(EgressRefusedException.class,
                () -> gate.pass(EgressRoute.REST_CLIENT, URI.create("https://user:hidden@other.example/private?token=hidden")));

        assertTrue(refused.getMessage().contains("other.example"), refused.getMessage());
        assertTrue(refused.getMessage().contains("qlawkus.egress.allow"), refused.getMessage());
        assertFalse(refused.getMessage().contains("hidden") || refused.getMessage().contains("private"),
                refused.getMessage());
    }

    @Test
    void aListedHostIsReached() {
        EgressGate gate = gate(Mode.ENFORCE, "example.com", "*.example.org", "git.example.net:8443");

        assertDoesNotThrow(() -> gate.pass(EgressRoute.WEB_FETCH, URI.create("https://example.com/page")));
        assertDoesNotThrow(() -> gate.pass(EgressRoute.WEB_FETCH, URI.create("http://docs.example.org/page")));
        assertDoesNotThrow(() -> gate.pass(EgressRoute.WEB_FETCH, URI.create("https://git.example.net:8443/")));
        assertEquals(3, ledger.destinations().size());
        assertEquals(List.of(), ledger.refused());
    }

    @Test
    void anAddressTheOwnerConfiguredNeedsNoEntryButOnlyOnItsPort() {
        EgressGate gate = gate(Mode.ENFORCE);

        assertDoesNotThrow(() -> gate.pass(EgressRoute.REST_CLIENT, URI.create("http://MODEL.internal:11434/v1/chat")));
        assertThrows(EgressRefusedException.class,
                () -> gate.pass(EgressRoute.REST_CLIENT, URI.create("http://model.internal:8080/")));
    }

    @Test
    void anAddressAddedLaterIsReachedAtOnce() {
        EgressGate gate = gate(Mode.ENFORCE);
        URI added = URI.create("https://mcp.example.com/sse");
        assertThrows(EgressRefusedException.class, () -> gate.pass(EgressRoute.MCP, added));

        own.add(added);

        assertDoesNotThrow(() -> gate.pass(EgressRoute.MCP, added));
    }

    @ParameterizedTest
    @ValueSource(strings = { "https://example.com@evil.example/", "https://example.com.evil.example/",
            "https://evilexample.com/", "https://example.com:22/", "https://93.184.216.34/", "/relative" })
    void anAddressThatOnlyLooksListedIsRefused(String address) {
        EgressGate gate = gate(Mode.ENFORCE, "example.com");

        assertThrows(EgressRefusedException.class, () -> gate.pass(EgressRoute.REST_CLIENT, URI.create(address)));
    }

    @Test
    void aRefusedRequestIsKeptApartFromTheOnesThatLeft() {
        EgressGate gate = gate(Mode.ENFORCE);
        for (int i = 0; i < 2; i++) {
            assertThrows(EgressRefusedException.class,
                    () -> gate.pass(EgressRoute.WEB_FETCH, URI.create("https://other.example/private")));
        }

        assertEquals(List.of(), ledger.destinations());
        Destination refused = ledger.refused().getFirst();
        assertEquals("other.example", refused.host());
        assertEquals(2, refused.requests());
        assertEquals(2, registry.get(AgentMeters.EGRESS_REQUESTS).tag("route", "web-fetch").tag("decision", "refused")
                .counter().count());
    }

    @ParameterizedTest
    @ValueSource(strings = { "OFF", "REPORT" })
    void nothingIsRefusedInTheOtherModes(Mode mode) {
        EgressGate gate = gate(mode, "example.com");

        assertDoesNotThrow(() -> gate.pass(EgressRoute.REST_CLIENT, URI.create("https://other.example/")));
        assertDoesNotThrow(() -> gate.pass(EgressRoute.REST_CLIENT, URI.create("/relative")));
        assertEquals(List.of(), ledger.refused());
    }

    @Test
    void anEntryThatIsNotAHostStopsTheStartAndNamesTheKey() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> gate(Mode.REPORT, "https://example.com"));

        assertTrue(refused.getMessage().contains("qlawkus.egress.allow"), refused.getMessage());
        assertFalse(refused.getMessage().contains("sandbox"), refused.getMessage());
    }
}
