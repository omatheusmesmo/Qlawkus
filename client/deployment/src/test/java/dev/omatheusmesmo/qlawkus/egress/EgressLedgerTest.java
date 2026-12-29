package dev.omatheusmesmo.qlawkus.egress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.egress.EgressLedger.Destination;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class EgressLedgerTest {

    private static final Instant START = Instant.parse("2026-01-01T10:00:00Z");

    private final AtomicReference<Instant> now = new AtomicReference<>(START);

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    private final EgressLedger ledger = ledger(AgentEgressConfig.Mode.REPORT);

    private EgressLedger ledger(AgentEgressConfig.Mode mode) {
        InstantSource source = now::get;
        return new EgressLedger(EgressGateTest.config(mode), new AgentMeters(registry), source.withZone(ZoneOffset.UTC));
    }

    @Test
    void aHostIsListedOnceWithHowOftenAndWhenItWasReached() {
        ledger.record(EgressRoute.REST_CLIENT, URI.create("https://api.example.com/v1/one"));
        now.set(START.plus(Duration.ofMinutes(5)));
        ledger.record(EgressRoute.REST_CLIENT, URI.create("https://API.example.com:443/v1/two"));

        assertEquals(List.of(new Destination("api.example.com", 443, EgressRoute.REST_CLIENT, START,
                START.plus(Duration.ofMinutes(5)), 2)), ledger.destinations());
    }

    @Test
    void theMostRecentDestinationComesFirst() {
        ledger.record(EgressRoute.WEB_FETCH, URI.create("http://one.example.com/"));
        now.set(START.plusSeconds(1));
        ledger.record(EgressRoute.MCP, URI.create("http://two.example.com:8080/"));

        assertEquals(List.of("two.example.com:8080", "one.example.com:80"),
                ledger.destinations().stream().map(seen -> seen.host() + ":" + seen.port()).toList());
    }

    @Test
    void theSameHostReachedInTwoWaysIsListedForEach() {
        ledger.record(EgressRoute.WEB_FETCH, URI.create("https://example.com/"));
        ledger.record(EgressRoute.MCP, URI.create("https://example.com/"));

        assertEquals(2, ledger.destinations().size());
    }

    @Test
    void anAddressKeepsNothingButTheHostAndThePort() {
        ledger.record(EgressRoute.MCP, URI.create("https://user:hidden@example.com/private/path?token=hidden#part"));
        ledger.record(EgressRoute.MCP, URI.create("http://user:hidden@my_service:9000/private"));

        assertEquals(List.of("example.com", "my_service"),
                ledger.destinations().stream().map(Destination::host).sorted().toList());
        assertEquals(9000, ledger.destinations().stream().filter(seen -> seen.host().equals("my_service"))
                .findFirst().orElseThrow().port());
    }

    @Test
    void anIpv6AddressIsKeptWhole() {
        ledger.record(EgressRoute.REST_CLIENT, URI.create("http://[2001:db8::1]:8080/v1"));

        assertEquals("[2001:db8::1]", ledger.destinations().getFirst().host());
        assertEquals(8080, ledger.destinations().getFirst().port());
    }

    @Test
    void anAddressWithoutAHostIsNotListed() {
        ledger.record(EgressRoute.REST_CLIENT, URI.create("/relative"));

        assertEquals(List.of(), ledger.destinations());
    }

    @Test
    void theListStopsGrowingAndCountsWhatItLeftOut() {
        for (int i = 0; i < EgressLedger.CAPACITY + 3; i++) {
            ledger.record(EgressRoute.WEB_FETCH, URI.create("https://host-" + i + ".example.com/"));
        }
        ledger.record(EgressRoute.WEB_FETCH, URI.create("https://host-0.example.com/"));

        assertEquals(EgressLedger.CAPACITY, ledger.destinations().size());
        assertEquals(3, ledger.unlisted());
        assertTrue(ledger.destinations().stream()
                .anyMatch(seen -> seen.host().equals("host-0.example.com") && seen.requests() == 2));
    }

    @Test
    void offKeepsAndCountsNothing() {
        EgressLedger off = ledger(AgentEgressConfig.Mode.OFF);

        off.record(EgressRoute.WEB_FETCH, URI.create("https://example.com/"));

        assertEquals(List.of(), off.destinations());
        assertTrue(registry.getMeters().isEmpty());
    }

    @Test
    void theMeterSaysHowARequestLeftAndNeverWhereItWent() {
        ledger.record(EgressRoute.WEB_FETCH, URI.create("https://example.com/"));

        assertEquals(1, registry.get(AgentMeters.EGRESS_REQUESTS).tag("route", "web-fetch").tag("decision", "allowed")
                .counter().count());
        assertEquals(2, registry.get(AgentMeters.EGRESS_REQUESTS).counter().getId().getTags().size());
    }

    @Test
    void theRefusedListKeepsTheMostRecentHosts() {
        for (int i = 0; i < EgressLedger.REFUSED_CAPACITY + 1; i++) {
            now.set(START.plusSeconds(i));
            ledger.refuse(EgressRoute.WEB_FETCH, URI.create("https://host-" + i + ".example.com/"));
        }

        assertEquals(EgressLedger.REFUSED_CAPACITY, ledger.refused().size());
        assertEquals("host-" + EgressLedger.REFUSED_CAPACITY + ".example.com", ledger.refused().getFirst().host());
        assertTrue(ledger.refused().stream().noneMatch(seen -> seen.host().equals("host-0.example.com")));
        assertEquals(List.of(), ledger.destinations());
    }
}
