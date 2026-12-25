package dev.omatheusmesmo.qlawkus.console.management;

import java.net.URI;
import java.util.List;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import dev.omatheusmesmo.qlawkus.dto.SessionListItem;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.OwnerSessions;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;

/**
 * Lists owner sessions and creates task sessions from the console. Close and resume use the REST API and
 * page links so the rules stay in one place.
 */
@Path("/console/sessions")
@Authenticated
public class SessionsConsoleResource {

    private final Template sessionsTemplate;
    private final Template rowsTemplate;
    private final OwnerSessions ownerSessions;

    public SessionsConsoleResource(
            @Location("console/sessions.html") Template sessionsTemplate,
            @Location("console/sessions-rows.html") Template rowsTemplate,
            OwnerSessions ownerSessions) {
        this.sessionsTemplate = sessionsTemplate;
        this.rowsTemplate = rowsTemplate;
        this.ownerSessions = ownerSessions;
    }

    @GET
    @Produces(MediaType.TEXT_HTML)
    public TemplateInstance page() {
        return sessionsTemplate.data("active", "sessions")
                .data("sessions", ownerSessions.list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED));
    }

    @POST
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    @Produces(MediaType.TEXT_HTML)
    public Response create(
            @FormParam("title") String title,
            @FormParam("lifetime") String lifetime,
            @HeaderParam("HX-Request") String hxRequest) {
        if (title != null && title.length() > 200) {
            throw new IllegalArgumentException("Title must not exceed 200 characters.");
        }
        Lifetime parsed = OwnerSessions.parseLifetime(lifetime);
        ownerSessions.createTask(title, parsed);
        List<SessionListItem> sessions = ownerSessions.list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED);
        TemplateInstance rows = rowsTemplate.data("sessions", sessions);
        if (hxRequest != null) {
            return Response.ok(rows.render()).build();
        }
        return Response.seeOther(URI.create("/console/sessions")).build();
    }

    @ServerExceptionMapper
    public Response badRequest(IllegalArgumentException failure) {
        return Response.status(Response.Status.BAD_REQUEST)
                .type(MediaType.TEXT_PLAIN)
                .entity(failure.getMessage())
                .build();
    }
}
