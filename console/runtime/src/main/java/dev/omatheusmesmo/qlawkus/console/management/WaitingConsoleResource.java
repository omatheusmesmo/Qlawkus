package dev.omatheusmesmo.qlawkus.console.management;

import java.util.List;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.console.ConsoleNavigation;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.waiting.WaitingList;
import dev.omatheusmesmo.qlawkus.waiting.WaitingSnapshot;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;

/**
 * The owner's waiting list. Decisions go through the existing admin endpoints; this page only reads
 * {@link WaitingList} and draws the actions those endpoints already offer.
 */
@Path("/console/waiting")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class WaitingConsoleResource {

    private final Template page;
    private final Template rows;
    private final WaitingList waiting;
    private final DynamicTaskScheduler tasks;
    private final ConsoleNavigation navigation;

    public WaitingConsoleResource(@Location("console/waiting.html") Template page,
            @Location("console/waiting-rows.html") Template rows, WaitingList waiting, DynamicTaskScheduler tasks,
            ConsoleNavigation navigation) {
        this.page = page;
        this.rows = rows;
        this.waiting = waiting;
        this.tasks = tasks;
        this.navigation = navigation;
    }

    @GET
    public TemplateInstance page() {
        WaitingSnapshot snapshot = waiting.snapshot();
        return page.data("active", "waiting").data("incomplete", snapshot.incomplete()).data("rows", rowsOf(snapshot));
    }

    @GET
    @Path("/rows")
    public TemplateInstance rows() {
        WaitingSnapshot snapshot = waiting.snapshot();
        return rows.data("incomplete", snapshot.incomplete()).data("rows", rowsOf(snapshot));
    }

    private List<WaitingRow> rowsOf(WaitingSnapshot snapshot) {
        boolean crews = navigation.hasFeature("crews");
        return snapshot.items().stream().map(entry -> WaitingRow.of(entry, tasks.zone(), crews)).toList();
    }
}
