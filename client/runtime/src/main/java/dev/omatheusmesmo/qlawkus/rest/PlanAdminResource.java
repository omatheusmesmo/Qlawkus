package dev.omatheusmesmo.qlawkus.rest;

import jakarta.inject.Inject;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.dto.PlanRunView;
import dev.omatheusmesmo.qlawkus.dto.PlanView;
import dev.omatheusmesmo.qlawkus.plan.PlanMode;
import dev.omatheusmesmo.qlawkus.plan.PlanRun;
import io.quarkus.security.Authenticated;

/**
 * Owner control of per-conversation plan mode for the console toggle and admin scripts. Every endpoint is
 * {@code @Authenticated}; no tool exposes {@link PlanMode} or {@link PlanRun}.
 */
@Path("/api/admin/plan/{conversation}")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class PlanAdminResource {

    private final PlanMode planMode;
    private final PlanRun planRun;

    @Inject
    public PlanAdminResource(PlanMode planMode, PlanRun planRun) {
        this.planMode = planMode;
        this.planRun = planRun;
    }

    @GET
    public PlanView status(@PathParam("conversation") String conversation) {
        return PlanView.of(conversation, planMode);
    }

    @PUT
    public Response enable(@PathParam("conversation") String conversation) {
        boolean saved = planMode.enable(conversation);
        return Response.status(saved ? Response.Status.OK : Response.Status.SERVICE_UNAVAILABLE)
                .entity(PlanView.of(conversation, planMode))
                .build();
    }

    @DELETE
    public Response disable(@PathParam("conversation") String conversation) {
        boolean saved = planMode.disable(conversation);
        return Response.status(saved ? Response.Status.OK : Response.Status.SERVICE_UNAVAILABLE)
                .entity(PlanView.of(conversation, planMode))
                .build();
    }

    /** Runs the plan of this {@code version}, as {@code GET} returned it. Another one is answered 409 and not run. */
    @POST
    @Path("approve")
    public Response approve(@PathParam("conversation") String conversation,
            @QueryParam("version") String version, @Context SecurityContext security) {
        String owner = security == null || security.getUserPrincipal() == null
                ? null
                : security.getUserPrincipal().getName();
        AgentDeliveryContext.Snapshot origin = new AgentDeliveryContext.Snapshot(conversation, ApiResource.REST_PROVIDER,
                null, owner, false);
        PlanRun.Result result = planRun.approve(conversation, version, origin);
        Response.Status http = switch (result.status()) {
            case NONE, EXPIRED, CHANGED -> Response.Status.CONFLICT;
            case COMPLETED, PAUSED_FOR_APPROVAL, DENIED, FAILED -> Response.Status.OK;
        };
        return Response.status(http).entity(PlanRunView.of(result)).build();
    }
}
