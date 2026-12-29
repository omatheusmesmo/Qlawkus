package dev.omatheusmesmo.qlawkus.egress;

import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.ws.rs.ext.Provider;

import org.jboss.resteasy.reactive.client.spi.ResteasyReactiveClientRequestContext;
import org.jboss.resteasy.reactive.client.spi.ResteasyReactiveClientRequestFilter;

/**
 * Checks and lists the requests of every REST client, those of the model providers included. The annotation alone registers it
 * for
 * all of them. It runs after the other filters, because one of those can end a request that then never leaves.
 */
@Provider
@Priority(Integer.MAX_VALUE)
public class EgressFilter implements ResteasyReactiveClientRequestFilter {

    private final EgressGate gate;

    @Inject
    public EgressFilter(EgressGate gate) {
        this.gate = gate;
    }

    @Override
    public void filter(ResteasyReactiveClientRequestContext request) {
        gate.pass(EgressRoute.REST_CLIENT, request.getUri());
    }
}
