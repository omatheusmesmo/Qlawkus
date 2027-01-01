package dev.omatheusmesmo.qlawkus.rest;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.autonomy.AutonomyPause;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyStatus;
import io.quarkus.security.Authenticated;

/**
 * Pauses and resumes everything the agent starts by itself. Each call answers with where the pause stands, and with 503
 * when the change could not be saved: a pause then holds only until the process ends, and a resume did not happen. The
 * model has no route here.
 */
@Path("/api/admin/autonomy")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class AutonomyAdminResource {

    private final AutonomyPause pause;

    @Inject
    public AutonomyAdminResource(AutonomyPause pause) {
        this.pause = pause;
    }

    @GET
    public AutonomyStatus status() {
        return pause.status();
    }

    @POST
    @Path("pause")
    public Response pause() {
        return answer(pause.pause());
    }

    @POST
    @Path("resume")
    public Response resume() {
        return answer(pause.resume());
    }

    private Response answer(boolean saved) {
        return Response.status(saved ? Response.Status.OK : Response.Status.SERVICE_UNAVAILABLE).entity(pause.status())
                .build();
    }
}
