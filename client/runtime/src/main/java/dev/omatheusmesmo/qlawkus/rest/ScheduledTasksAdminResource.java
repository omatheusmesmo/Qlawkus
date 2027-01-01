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
import dev.omatheusmesmo.qlawkus.task.TaskRunResult;
import io.quarkus.security.Authenticated;

@Authenticated
@Path("/api/admin/scheduled-tasks")
@Produces(MediaType.APPLICATION_JSON)
public class ScheduledTasksAdminResource {
    private final DynamicTaskScheduler tasks;

    public ScheduledTasksAdminResource(DynamicTaskScheduler tasks) {
        this.tasks = tasks;
    }

    /** Runs a scheduled task once now without moving its next time or retiring a one-time task. */
    @POST
    @Path("/{id}/run")
    public Response run(@PathParam("id") String id) {
        TaskRunResult result = tasks.runNow(id);
        return switch (result.outcome()) {
            case NOT_FOUND -> refused(Response.Status.NOT_FOUND, "No agent-scheduled task with that ID.");
            case MISSED -> refused(Response.Status.CONFLICT, "This task was missed and cannot be run.");
            case INVALID -> refused(Response.Status.CONFLICT, "This task has an invalid schedule and cannot be run.");
            case ALREADY_RUNNING -> refused(Response.Status.CONFLICT, "This task is already running.");
            case QUEUED -> ran(id, "QUEUED", "Task ran and its reply was queued for delivery.");
            case KEPT -> ran(id, "KEPT", "Task ran and its reply was kept in the conversation.");
            case NO_REPLY -> ran(id, "NO_REPLY", "Task ran and had nothing to send.");
            case SKIPPED -> ran(id, "SKIPPED", "Task was skipped because its previous crew is still running.");
            case SPEND_LIMIT -> refused(Response.Status.TOO_MANY_REQUESTS,
                    result.detail() == null || result.detail().isBlank()
                            ? "Stopped by the spending limit."
                            : result.detail());
            case FAILED -> refused(Response.Status.INTERNAL_SERVER_ERROR,
                    result.detail() == null ? "Task failed while running."
                            : "Task failed while running (" + result.detail() + ").");
        };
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

    private static Response ran(String id, String outcome, String message) {
        return Response.ok(Map.of("taskId", id, "outcome", outcome, "message", message)).build();
    }

    private static Response refused(Response.Status status, String reason) {
        return Response.status(status).entity(Map.of("error", reason)).build();
    }
}
