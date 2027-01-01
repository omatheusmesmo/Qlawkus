package dev.omatheusmesmo.qlawkus.triggers;

import java.io.IOException;
import java.io.InputStream;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import io.smallrye.common.annotation.Blocking;

/**
 * The public inbound webhook. There is no {@code @Authenticated}: the secret of the trigger is the credential.
 * The body is read as raw bytes, up to the same length for every name, and is never parsed.
 */
@Path("/api/triggers")
@Blocking
public class TriggerResource {

    private final TriggerIngress ingress;

    @Inject
    public TriggerResource(TriggerIngress ingress) {
        this.ingress = ingress;
    }

    @POST
    @Path("/{name}")
    @Consumes(MediaType.WILDCARD)
    @Produces(MediaType.APPLICATION_JSON)
    public Response fire(@PathParam("name") String name, @HeaderParam("Authorization") String authorization,
            @HeaderParam("X-Hub-Signature-256") String signature, @HeaderParam("X-GitHub-Event") String githubEvent,
            @HeaderParam("X-GitHub-Delivery") String githubDelivery, InputStream body) throws IOException {
        byte[] payload = body == null ? new byte[0] : body.readNBytes(ingress.bytesToRead());
        TriggerResult result = ingress.accept(name, authorization, signature, githubEvent, githubDelivery, payload);
        return switch (result.decision()) {
            case ACCEPTED -> Response.accepted(new TriggerAccepted(result.runId())).build();
            case IGNORED -> Response.accepted().build();
            case UNAUTHORIZED -> Response.status(Response.Status.UNAUTHORIZED).build();
            case PAUSED, NO_DESTINATION -> Response.status(Response.Status.SERVICE_UNAVAILABLE).build();
            case TOO_LARGE -> Response.status(Response.Status.REQUEST_ENTITY_TOO_LARGE).build();
            case RATE_LIMITED -> Response.status(Response.Status.TOO_MANY_REQUESTS).build();
        };
    }
}
