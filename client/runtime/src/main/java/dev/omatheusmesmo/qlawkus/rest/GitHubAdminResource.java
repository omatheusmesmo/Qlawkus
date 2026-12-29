package dev.omatheusmesmo.qlawkus.rest;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;

import org.jboss.resteasy.reactive.RestForm;

import dev.omatheusmesmo.qlawkus.dto.GitHubConnectionRequest;
import dev.omatheusmesmo.qlawkus.dto.GitHubConnectionView;
import dev.omatheusmesmo.qlawkus.dto.PermissionAuditView;
import dev.omatheusmesmo.qlawkus.dto.PermissionChangeView;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Actor;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Outcome;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Status;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubConnection;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubConnectionService;
import io.quarkus.security.Authenticated;

/**
 * The GitHub account commands work with. A change holds at once. No tool reaches it, and no answer holds the token.
 */
@Path("/api/admin/github")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class GitHubAdminResource {

    private static final String ADMIN_ACTOR = "admin-api";

    private final GitHubConnection connection;

    private final GitHubConnectionService service;

    @Inject
    public GitHubAdminResource(GitHubConnection connection, GitHubConnectionService service) {
        this.connection = connection;
        this.service = service;
    }

    @GET
    public GitHubConnectionView view() {
        return connection.current()
                .map(current -> new GitHubConnectionView(true, current.login().orElse(null),
                        current.gitName().orElse(null), current.gitEmail().orElse(null),
                        connection.ownedByOwner() ? "owner" : "configuration"))
                .orElseGet(() -> new GitHubConnectionView(false, null, null, null, null));
    }

    @PUT
    @Consumes(MediaType.APPLICATION_JSON)
    public Response connect(GitHubConnectionRequest body, @Context SecurityContext security) {
        return body == null ? connect(null, null, null, security)
                : connect(body.token(), body.gitName(), body.gitEmail(), security);
    }

    /** Form-encoded variant for the server-rendered console. */
    @PUT
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public Response connect(@RestForm String token, @RestForm String gitName, @RestForm String gitEmail,
            @Context SecurityContext security) {
        return respond(service.connect(token, gitName, gitEmail, actor(security)), Response.Status.BAD_REQUEST);
    }

    @DELETE
    public Response disconnect(@Context SecurityContext security) {
        return respond(service.disconnect(actor(security)), Response.Status.CONFLICT);
    }

    @GET
    @Path("audit")
    public List<PermissionAuditView> audit() {
        return service.audit().stream().map(PermissionAuditView::of).toList();
    }

    private static Actor actor(SecurityContext security) {
        return Actor.admin(security.getUserPrincipal() == null ? ADMIN_ACTOR
                : ADMIN_ACTOR + ":" + security.getUserPrincipal().getName());
    }

    private static Response respond(Outcome outcome, Response.Status refused) {
        if (outcome.status() == Status.REJECTED) {
            return Response.status(refused).entity(Map.of("error", outcome.message())).build();
        }
        return Response.ok(PermissionChangeView.of(outcome)).build();
    }
}
