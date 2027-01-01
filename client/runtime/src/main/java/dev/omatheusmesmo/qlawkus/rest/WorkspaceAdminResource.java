package dev.omatheusmesmo.qlawkus.rest;

import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceDiff;
import io.quarkus.security.Authenticated;

/** The owner's read-only view of what changed in the repositories of the workspace. */
@Path("/api/admin/workspace/repositories")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class WorkspaceAdminResource {

    private final WorkspaceDiff workspace;

    @Inject
    public WorkspaceAdminResource(WorkspaceDiff workspace) {
        this.workspace = workspace;
    }

    @GET
    public Response list() {
        return answer(Response.Status.OK, workspace.repositories());
    }

    @GET
    @Path("diff")
    public Response diff(@QueryParam("repository") String repository) {
        if (repository == null || repository.isBlank()) {
            return error(Response.Status.BAD_REQUEST, "The repository parameter is required.");
        }
        return switch (workspace.diff(repository)) {
            case WorkspaceDiff.Outcome.Found found -> answer(Response.Status.OK, found.view());
            case WorkspaceDiff.Outcome.Refused refused -> error(Response.Status.BAD_REQUEST, refused.reason());
            case WorkspaceDiff.Outcome.Missing missing -> error(Response.Status.NOT_FOUND, missing.reason());
            case WorkspaceDiff.Outcome.Failed failed -> error(Response.Status.SERVICE_UNAVAILABLE, failed.reason());
        };
    }

    private static Response error(Response.Status status, String reason) {
        return answer(status, Map.of("error", reason));
    }

    private static Response answer(Response.Status status, Object body) {
        return Response.status(status).entity(body).header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }
}
