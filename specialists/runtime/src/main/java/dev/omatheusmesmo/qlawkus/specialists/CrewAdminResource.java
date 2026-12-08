package dev.omatheusmesmo.qlawkus.specialists;

import java.util.Map;

import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;
import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import io.smallrye.common.annotation.Blocking;

@Path("/api/admin/crews")
@Authenticated
@Blocking
@Produces(MediaType.APPLICATION_JSON)
public class CrewAdminResource {

    private final CrewService crews;
    private final SecurityIdentity identity;
    private final AdminAuthConfig admin;

    public CrewAdminResource(CrewService crews, SecurityIdentity identity, AdminAuthConfig admin) {
        this.crews = crews;
        this.identity = identity;
        this.admin = admin;
    }

    @GET
    public Response list() {
        requireOwner();
        return uncached(crews.list().toArray(Crew[]::new));
    }

    @GET
    @Path("/{id}")
    public Response get(@PathParam("id") String id) {
        requireOwner();
        return uncached(crews.status(id));
    }

    @POST
    @Path("/{id}/cancel")
    public Response cancel(@PathParam("id") String id) {
        requireOwner();
        return uncached(crews.cancel(id));
    }

    @ServerExceptionMapper
    public Response crewProblem(SpecialistProblem failure) {
        return Response.status(failure.status()).entity(Map.of("error", failure.getMessage())).build();
    }

    private static Response uncached(Object body) {
        return Response.ok(body).header("Cache-Control", "private, no-store").build();
    }

    private void requireOwner() {
        if (!admin.username().equals(identity.getPrincipal().getName())) {
            throw new ForbiddenException();
        }
    }
}
