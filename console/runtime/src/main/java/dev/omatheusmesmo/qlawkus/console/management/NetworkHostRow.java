package dev.omatheusmesmo.qlawkus.console.management;

import java.time.ZoneId;

import dev.omatheusmesmo.qlawkus.dto.EgressView;

/**
 * One host of the network page.
 *
 * @param address the host, with the port unless it is 443
 * @param allowed whether the list lets a request to it through
 */
record NetworkHostRow(String address, String route, boolean allowed, TimeLabel last, long requests) {

    private static final int HTTPS = 443;

    static NetworkHostRow of(EgressView.Destination host, ZoneId zone) {
        return new NetworkHostRow(host.port() == HTTPS ? host.host() : host.host() + ":" + host.port(), host.route(),
                host.allowed(), TimeLabel.of(host.last(), zone), host.requests());
    }
}
