package dev.omatheusmesmo.qlawkus.rest;

import java.util.Map;

import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import io.quarkus.security.Authenticated;

@Authenticated
@Path("/api/admin/scheduled-tasks")
@Produces(MediaType.APPLICATION_JSON)
public class ScheduledTasksAdminResource {
    private final DynamicTaskScheduler tasks;

    public ScheduledTasksAdminResource(DynamicTaskScheduler tasks) {
        this.tasks = tasks;
    }

    @DELETE
    @Path("/{id}")
    public Response cancel(@PathParam("id") String id) {
        if (tasks.cancel(id)) {
            return Response.noContent().build();
        }
        return Response.status(Response.Status.NOT_FOUND)
                .entity(Map.of("error", "No agent-scheduled task with that ID."))
                .build();
    }

    @ServerExceptionMapper
    public Response cancelFailed(IllegalStateException failure) {
        return Response.status(Response.Status.SERVICE_UNAVAILABLE)
                .entity(Map.of("error", "Could not remove the task. It stays scheduled."))
                .build();
    }
}
