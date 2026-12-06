package dev.omatheusmesmo.qlawkus.console.crews;

import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;
import dev.omatheusmesmo.qlawkus.specialists.Crew;
import dev.omatheusmesmo.qlawkus.specialists.CrewService;
import dev.omatheusmesmo.qlawkus.specialists.SpecialistProblem;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

/**
 * The owner's view of background crews: the list, one crew's detail, and the fragment the detail polls while
 * the crew runs. Reads only. Cancel is driven from the page against {@code /api/admin/crews/{id}/cancel}, so the
 * console never re-implements it.
 */
@Path("/console/crews")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class CrewsConsoleResource {

    private final Template listPage;
    private final Template detailPage;
    private final Template livePage;
    private final CrewService crews;
    private final DynamicTaskScheduler tasks;
    private final AdminAuthConfig admin;
    private final SecurityIdentity identity;

    public CrewsConsoleResource(@Location("console/crews.html") Template listPage,
            @Location("console/crew.html") Template detailPage,
            @Location("console/crew-live.html") Template livePage, CrewService crews,
            DynamicTaskScheduler tasks, AdminAuthConfig admin, SecurityIdentity identity) {
        this.listPage = listPage;
        this.detailPage = detailPage;
        this.livePage = livePage;
        this.crews = crews;
        this.tasks = tasks;
        this.admin = admin;
        this.identity = identity;
    }

    @GET
    public TemplateInstance list() {
        requireOwner();
        List<CrewRow> rows = CrewViews.rows(board(), Instant.now(), tasks.zone());
        long active = rows.stream().filter(CrewRow::active).count();
        return listPage.data("active", "crews").data("rows", rows).data("activeCount", active);
    }

    @GET
    @Path("/{id}")
    public TemplateInstance detail(@PathParam("id") String id) {
        requireOwner();
        return detailPage.data("active", "crews").data("crew", view(id));
    }

    @GET
    @Path("/{id}/live")
    public TemplateInstance live(@PathParam("id") String id) {
        requireOwner();
        return livePage.data("crew", view(id));
    }

    private CrewView view(String id) {
        Crew crew = read(() -> crews.status(id));
        return CrewViews.view(crew, Instant.now(), tasks.zone(), crews.workerShare(crew));
    }

    private List<Crew> board() {
        return read(crews::list);
    }

    private static <T> T read(Supplier<T> source) {
        try {
            return source.get();
        } catch (SpecialistProblem problem) {
            throw new WebApplicationException(problem.getMessage(), problem.status());
        }
    }

    private void requireOwner() {
        if (!admin.username().equals(identity.getPrincipal().getName())) {
            throw new ForbiddenException();
        }
    }
}
