package dev.omatheusmesmo.qlawkus.dto;

import java.time.Instant;
import java.util.List;

import dev.omatheusmesmo.qlawkus.egress.EgressLedger;

/**
 * The hosts the agent itself reached.
 *
 * @param mode REPORT or OFF, which lists nothing
 * @param since when the list starts, which is the last start of the agent
 * @param unlisted requests to a host that found the list full
 */
public record EgressView(String mode, Instant since, List<Destination> destinations, long unlisted) {

    /**
     * @param route {@code rest-client}, {@code web-fetch} or {@code mcp}
     */
    public record Destination(String host, int port, String route, Instant first, Instant last, long requests) {
    }

    public static EgressView of(EgressLedger ledger) {
        return new EgressView(ledger.mode().name(), ledger.since(), ledger.destinations().stream()
                .map(seen -> new Destination(seen.host(), seen.port(), seen.route().label(), seen.first(), seen.last(),
                        seen.requests()))
                .toList(), ledger.unlisted());
    }
}
