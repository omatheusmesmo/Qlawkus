package dev.omatheusmesmo.qlawkus.rest;

import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import dev.omatheusmesmo.qlawkus.waiting.WaitingList;
import dev.omatheusmesmo.qlawkus.waiting.WaitingRefused;
import dev.omatheusmesmo.qlawkus.waiting.WaitingSnapshot;
import io.quarkus.security.Authenticated;

/**
 * The owner's waiting list. A read never marks an item seen. Dismissing hides a finished wait from
 * this list and changes nothing on the crew, approval or task itself.
 */
@Path("/api/admin/waiting")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class WaitingAdminResource {

    private final WaitingList waiting;

    @Inject
    public WaitingAdminResource(WaitingList waiting) {
        this.waiting = waiting;
    }

    @GET
    public WaitingSnapshot list() {
        return waiting.snapshot();
    }

    @DELETE
    @Path("{key}")
    public Response dismiss(@PathParam("key") String key) {
        waiting.dismiss(key);
        return Response.noContent().build();
    }

    @ServerExceptionMapper
    public Response refused(WaitingRefused refused) {
        return Response.status(refused.status()).entity(Map.of("error", refused.getMessage())).build();
    }
}
