package dev.omatheusmesmo.qlawkus.dto;

import java.time.Instant;
import java.util.List;

import dev.omatheusmesmo.qlawkus.egress.EgressLedger;
import dev.omatheusmesmo.qlawkus.egress.EgressPolicy;

/**
 * The hosts the agent itself reached, and the ones it was kept from.
 *
 * @param mode REPORT, ENFORCE or OFF, which lists nothing
 * @param since when the lists start, which is the last start of the agent
 * @param refused requests that were not sent, because the host is not on the list
 * @param unlisted requests to a host that found the list of destinations full
 */
public record EgressView(String mode, Instant since, List<Destination> destinations, List<Destination> refused,
        long unlisted) {

    /**
     * @param route {@code rest-client}, {@code web-fetch} or {@code mcp}
     * @param allowed whether ENFORCE lets a request to this host through
     */
    public record Destination(String host, int port, String route, boolean allowed, Instant first, Instant last,
            long requests) {
    }

    public static EgressView of(EgressLedger ledger, EgressPolicy policy) {
        return new EgressView(ledger.mode().name(), ledger.since(), view(ledger.destinations(), policy),
                view(ledger.refused(), policy), ledger.unlisted());
    }

    private static List<Destination> view(List<EgressLedger.Destination> list, EgressPolicy policy) {
        return list.stream().map(seen -> new Destination(seen.host(), seen.port(), seen.route().label(),
                policy.allows(seen), seen.first(), seen.last(), seen.requests())).toList();
    }
}
