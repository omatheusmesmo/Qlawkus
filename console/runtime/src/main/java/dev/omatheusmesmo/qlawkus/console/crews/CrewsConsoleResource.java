package dev.omatheusmesmo.qlawkus.console.crews;

import jakarta.enterprise.inject.Instance;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.jboss.resteasy.reactive.RestForm;

import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;
import io.smallrye.common.annotation.Blocking;

/**
 * The routes of the Crews page: the list, one crew's detail, the fragment the detail polls while the crew runs,
 * and the owner actions. Every route hands over to {@link CrewsPage}.
 *
 * <p>
 * The resource itself is always registered, because Quarkus REST registers every {@code @Path} class of an
 * indexed jar. It names no specialists type: the work is done by {@link CrewsPage}, reached through {@link CrewsRoutes}, which
 * exists only with the specialists extension, and a distribution without it gets a 404.
 */
@Path("/console/crews")
@Authenticated
@Blocking
@Produces(MediaType.TEXT_HTML)
public class CrewsConsoleResource {

    private final Instance<CrewsRoutes> page;

    public CrewsConsoleResource(Instance<CrewsRoutes> page) {
        this.page = page;
    }

    @GET
    public TemplateInstance list() {
        return page().list();
    }

    @GET
    @Path("/{id}")
    public TemplateInstance detail(@PathParam("id") String id) {
        return page().detail(id);
    }

    @GET
    @Path("/{id}/live")
    public TemplateInstance live(@PathParam("id") String id) {
        return page().live(id);
    }

    @POST
    @Path("/{id}/questions/{questionId}/answer")
    public Response answerQuestion(@PathParam("id") String id, @PathParam("questionId") String questionId,
            @RestForm String answer, @RestForm String optionIndex, @HeaderParam("HX-Request") String hxRequest) {
        return page().answerQuestion(id, questionId, answer, optionIndex, hxRequest);
    }

    @POST
    @Path("/{id}/notes")
    public Response addCrewNote(@PathParam("id") String id, @RestForm String note,
            @HeaderParam("HX-Request") String hxRequest) {
        return page().addCrewNote(id, note, hxRequest);
    }

    @POST
    @Path("/{id}/workers/{worker}/notes")
    public Response addWorkerNote(@PathParam("id") String id, @PathParam("worker") String worker,
            @RestForm String note, @HeaderParam("HX-Request") String hxRequest) {
        return page().addWorkerNote(id, worker, note, hxRequest);
    }

    @POST
    @Path("/{id}/workers/{worker}/cancel")
    public Response cancelWorker(@PathParam("id") String id, @PathParam("worker") String worker,
            @HeaderParam("HX-Request") String hxRequest) {
        return page().cancelWorker(id, worker, hxRequest);
    }

    @POST
    @Path("/{id}/workers/{worker}/retry")
    public Response retryWorker(@PathParam("id") String id, @PathParam("worker") String worker,
            @RestForm String note, @HeaderParam("HX-Request") String hxRequest) {
        return page().retryWorker(id, worker, note, hxRequest);
    }

    private CrewsRoutes page() {
        if (page.isUnsatisfied()) {
            throw new NotFoundException();
        }
        return page.get();
    }
}
