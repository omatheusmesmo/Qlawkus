package dev.omatheusmesmo.qlawkus.egress;

import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.ws.rs.ext.Provider;

import org.jboss.resteasy.reactive.client.spi.ResteasyReactiveClientRequestContext;
import org.jboss.resteasy.reactive.client.spi.ResteasyReactiveClientRequestFilter;

/**
 * Lists the requests of every REST client, those of the model providers included. The annotation alone registers it for
 * all of them. It runs after the other filters, because one of those can end a request that then never leaves.
 */
@Provider
@Priority(Integer.MAX_VALUE)
public class EgressReportFilter implements ResteasyReactiveClientRequestFilter {

    private final EgressLedger ledger;

    @Inject
    public EgressReportFilter(EgressLedger ledger) {
        this.ledger = ledger;
    }

    @Override
    public void filter(ResteasyReactiveClientRequestContext request) {
        ledger.record(EgressRoute.REST_CLIENT, request.getUri());
    }
}
