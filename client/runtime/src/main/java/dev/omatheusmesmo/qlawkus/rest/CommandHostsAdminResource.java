package dev.omatheusmesmo.qlawkus.rest;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;

import org.jboss.resteasy.reactive.RestForm;

import dev.omatheusmesmo.qlawkus.dto.CommandHostRequest;
import dev.omatheusmesmo.qlawkus.dto.CommandHostsView;
import dev.omatheusmesmo.qlawkus.dto.PermissionAuditView;
import dev.omatheusmesmo.qlawkus.dto.PermissionChangeView;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Actor;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Outcome;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Status;
import dev.omatheusmesmo.qlawkus.sandbox.egress.EgressHosts;
import dev.omatheusmesmo.qlawkus.sandbox.egress.EgressStartup;
import io.quarkus.security.Authenticated;

/** The owner's list of the hosts commands can reach. A change holds at once. No tool reaches it. */
@Path("/api/admin/command-hosts")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class CommandHostsAdminResource {

    private static final String ADMIN_ACTOR = "admin-api";

    private final EgressHosts hosts;

    private final EgressStartup network;

    @Inject
    public CommandHostsAdminResource(EgressHosts hosts, EgressStartup network) {
        this.hosts = hosts;
        this.network = network;
    }

    @GET
    public CommandHostsView view() {
        List<CommandHostsView.Host> listed = hosts.list().stream()
                .map(host -> new CommandHostsView.Host(host.host(), host.configured() ? "configuration" : "owner"))
                .toList();
        return new CommandHostsView(network.reach().map(Enum::name).orElse(null), listed);
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    public Response add(CommandHostRequest body, @Context SecurityContext security) {
        return add(body == null ? null : body.host(), security);
    }

    /** Form-encoded variant for the server-rendered console. */
    @POST
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public Response add(@RestForm String host, @Context SecurityContext security) {
        return respond(hosts.add(host, actor(security)));
    }

    @DELETE
    @Path("{host}")
    public Response remove(@PathParam("host") String host, @Context SecurityContext security) {
        return respond(hosts.remove(host, actor(security)));
    }

    @GET
    @Path("audit")
    public List<PermissionAuditView> audit() {
        return hosts.audit().stream().map(PermissionAuditView::of).toList();
    }

    private static Actor actor(SecurityContext security) {
        return Actor.admin(security.getUserPrincipal() == null ? ADMIN_ACTOR
                : ADMIN_ACTOR + ":" + security.getUserPrincipal().getName());
    }

    private static Response respond(Outcome outcome) {
        if (outcome.status() == Status.REJECTED) {
            return Response.status(Response.Status.BAD_REQUEST).entity(Map.of("error", outcome.message())).build();
        }
        return Response.ok(PermissionChangeView.of(outcome)).build();
    }
}
