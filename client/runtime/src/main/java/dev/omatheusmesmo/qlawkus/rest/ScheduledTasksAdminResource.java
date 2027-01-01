package dev.omatheusmesmo.qlawkus.rest;

import java.util.Map;

import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.POST;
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

    /** Lets a task that failed too often run again. */
    @POST
    @Path("/{id}/resume")
    public Response resume(@PathParam("id") String id) {
        try {
            return tasks.resume(id).isPresent() ? Response.noContent().build()
                    : refused(Response.Status.NOT_FOUND, "No paused task with that ID.");
        } catch (IllegalArgumentException _) {
            return refused(Response.Status.CONFLICT, "The schedule of this task never fires again. Cancel it.");
        } catch (IllegalStateException _) {
            return refused(Response.Status.SERVICE_UNAVAILABLE, "Could not save the task. It stays paused.");
        }
    }

    @DELETE
    @Path("/{id}")
    public Response cancel(@PathParam("id") String id) {
        if (tasks.cancel(id)) {
            return Response.noContent().build();
        }
        return refused(Response.Status.NOT_FOUND, "No agent-scheduled task with that ID.");
    }

    @ServerExceptionMapper
    public Response cancelFailed(IllegalStateException failure) {
        return refused(Response.Status.SERVICE_UNAVAILABLE, "Could not remove the task. It stays scheduled.");
    }

    private static Response refused(Response.Status status, String reason) {
        return Response.status(status).entity(Map.of("error", reason)).build();
    }
}
