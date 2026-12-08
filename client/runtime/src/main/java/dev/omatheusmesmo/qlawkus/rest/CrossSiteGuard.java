package dev.omatheusmesmo.qlawkus.rest;

import java.util.Map;
import java.util.Optional;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.jboss.resteasy.reactive.server.ServerRequestFilter;

/**
 * Refuses, with 403 and an {@code error} message, a state-changing request to the console, the admin API
 * or the chat endpoints that a browser marks as started by another site. It runs before routing, so the
 * method and the endpoint do not matter and nothing is decided, run or changed; the rule is in
 * {@link CrossSitePolicy}.
 */
public class CrossSiteGuard {

    static final String MESSAGE = "Refused: a cross-site request cannot act on the console or the admin API.";

    @ServerRequestFilter(preMatching = true)
    public Optional<Response> refuseCrossSite(ContainerRequestContext request) {
        String path = request.getUriInfo().getRequestUri().getPath();
        if (!CrossSitePolicy.guards(request.getMethod(), path)) {
            return Optional.empty();
        }
        String authority = request.getUriInfo().getRequestUri().getRawAuthority();
        if (CrossSitePolicy.allowed(request.getHeaderString("Sec-Fetch-Site"), request.getHeaderString("Origin"),
                authority)) {
            return Optional.empty();
        }
        return Optional.of(Response.status(Response.Status.FORBIDDEN)
                .type(MediaType.APPLICATION_JSON)
                .entity(Map.of("error", MESSAGE))
                .build());
    }
}
