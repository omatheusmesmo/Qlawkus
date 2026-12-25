package dev.omatheusmesmo.qlawkus.rest;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;
import dev.omatheusmesmo.qlawkus.tool.shell.JobRegistry;
import io.quarkus.security.Authenticated;

/**
 * The owner's view of the background jobs the agent started, and the way to stop one. Unlike the tools the model
 * calls, which only reach the jobs of their own conversation, the owner sees every job. Stopping answers 204, an
 * unknown id 404 with an {@code error} message. Every endpoint is {@code @Authenticated} and the model has no route
 * to any of them.
 */
@Path("/api/admin/jobs")
@Authenticated
public class JobsAdminResource {

    private final JobRegistry jobs;

    @Inject
    public JobsAdminResource(JobRegistry jobs) {
        this.jobs = jobs;
    }

    @GET
    public List<JobInfo> list() {
        return jobs.listAll();
    }

    @POST
    @Path("{id}/stop")
    public Response stop(@PathParam("id") String id) {
        JobInfo stopped = jobs.stopAny(id);
        if (JobRegistry.UNKNOWN.equals(stopped.state())) {
            return Response.status(Response.Status.NOT_FOUND).entity(Map.of("error", stopped.message())).build();
        }
        return Response.noContent().build();
    }
}
