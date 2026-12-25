package dev.omatheusmesmo.qlawkus.rest;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import dev.omatheusmesmo.qlawkus.dto.CreateSessionRequest;
import dev.omatheusmesmo.qlawkus.dto.SessionContextItem;
import dev.omatheusmesmo.qlawkus.dto.SessionListItem;
import dev.omatheusmesmo.qlawkus.dto.SessionMessagesPage;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.OwnerSessions;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.session.UnknownSessionException;
import io.quarkus.security.Authenticated;

/**
 * Authenticated session management for scripts and the console. Lists, creates and closes task sessions
 * and returns context snapshots matching the messaging {@code /context} command.
 */
@Path("/api/sessions")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class SessionsResource {

    private final OwnerSessions sessions;

    @Inject
    public SessionsResource(OwnerSessions sessions) {
        this.sessions = sessions;
    }

    @GET
    public List<SessionListItem> list(@QueryParam("status") String status) {
        if (status == null || status.isBlank()) {
            return sessions.list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED);
        }
        SessionStatus filter = OwnerSessions.parseStatusFilter(status);
        return sessions.list(filter);
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    public Response create(@Valid CreateSessionRequest request) {
        CreateSessionRequest body = request == null ? new CreateSessionRequest(null, null) : request;
        Lifetime lifetime = OwnerSessions.parseLifetime(body.lifetime());
        SessionListItem created = sessions.createTask(body.title(), lifetime);
        return Response.status(Response.Status.CREATED).entity(created).build();
    }

    @GET
    @Path("{id}")
    public SessionListItem one(@PathParam("id") String id) {
        return sessions.requireOpen(id);
    }

    @POST
    @Path("{id}/close")
    public Response close(@PathParam("id") String id) {
        sessions.close(id);
        return Response.noContent().build();
    }

    @GET
    @Path("{id}/context")
    public SessionContextItem context(@PathParam("id") String id) {
        return sessions.context(id);
    }

    @GET
    @Path("{id}/messages")
    public SessionMessagesPage messages(@PathParam("id") String id, @QueryParam("before") Integer before,
            @QueryParam("limit") Integer limit) {
        return sessions.messages(id, before, limit);
    }

    @ServerExceptionMapper
    public Response unknownSession(UnknownSessionException failure) {
        return Response.status(Response.Status.NOT_FOUND).entity(Map.of("error", failure.getMessage())).build();
    }

    @ServerExceptionMapper
    public Response mainClose(OwnerSessions.MainSessionCloseException failure) {
        return Response.status(Response.Status.CONFLICT).entity(Map.of("error", failure.getMessage())).build();
    }

    @ServerExceptionMapper
    public Response badRequest(IllegalArgumentException failure) {
        return Response.status(Response.Status.BAD_REQUEST).entity(Map.of("error", failure.getMessage())).build();
    }
}
