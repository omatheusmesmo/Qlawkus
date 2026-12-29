package dev.omatheusmesmo.qlawkus.console.management;

import java.time.ZoneId;
import java.util.List;

import dev.omatheusmesmo.qlawkus.dto.EgressView;

/**
 * The hosts of the agent as the network page shows them.
 *
 * @param mode REPORT, ENFORCE or OFF
 * @param offTheList how many of {@code reached} the list would refuse
 * @param unlisted requests to a host that found the list full
 */
record NetworkView(String mode, TimeLabel since, List<NetworkHostRow> reached, List<NetworkHostRow> refused,
        long offTheList, long unlisted) {

    static NetworkView of(EgressView egress, ZoneId zone) {
        List<NetworkHostRow> reached = rows(egress.destinations(), zone);
        return new NetworkView(egress.mode(), TimeLabel.of(egress.since(), zone), reached, rows(egress.refused(), zone),
                reached.stream().filter(row -> !row.allowed()).count(), egress.unlisted());
    }

    private static List<NetworkHostRow> rows(List<EgressView.Destination> hosts, ZoneId zone) {
        return hosts.stream().map(host -> NetworkHostRow.of(host, zone)).toList();
    }
}
