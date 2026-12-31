package dev.omatheusmesmo.qlawkus.console.management;

import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import io.quarkus.security.Authenticated;

/**
 * Puts away the list of first tasks. The pages that show it render it themselves, and the answer is an empty page and not
 * a 204, which HTMX takes as nothing to swap.
 */
@Path("/console/first-tasks")
@Authenticated
public class FirstTasksConsoleResource {

    private final FirstTasks tasks;

    public FirstTasksConsoleResource(FirstTasks tasks) {
        this.tasks = tasks;
    }

    @POST
    @Path("/dismiss")
    @Produces(MediaType.TEXT_HTML)
    public String dismiss() {
        tasks.dismiss();
        return "";
    }
}
