package dev.omatheusmesmo.qlawkus.rest;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;

import org.jboss.resteasy.reactive.RestForm;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import dev.omatheusmesmo.qlawkus.dto.AcknowledgeFindingRequest;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityFinding;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityReport;
import io.quarkus.security.Authenticated;

/** The risky settings this instance runs with, and the owner's word on the deliberate ones. No tool reaches it. */
@Path("/api/admin/security")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class SecurityAdminResource {

    private static final String ADMIN_ACTOR = "admin-api";

    private final SecurityReport report;

    @Inject
    public SecurityAdminResource(SecurityReport report) {
        this.report = report;
    }

    @GET
    public List<SecurityFinding> findings() {
        return report.findings();
    }

    @PUT
    @Path("{check}/acknowledgement")
    @Consumes(MediaType.APPLICATION_JSON)
    public SecurityFinding acknowledge(@PathParam("check") String check, AcknowledgeFindingRequest body,
            @Context SecurityContext security) {
        return report.acknowledge(check, body == null ? null : body.reason(), actor(security));
    }

    /** Form-encoded variant for the server-rendered console. */
    @PUT
    @Path("{check}/acknowledgement")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public SecurityFinding acknowledge(@PathParam("check") String check, @RestForm String reason,
            @Context SecurityContext security) {
        return report.acknowledge(check, reason, actor(security));
    }

    @DELETE
    @Path("{check}/acknowledgement")
    public Response withdraw(@PathParam("check") String check, @Context SecurityContext security) {
        return report.withdraw(check, actor(security)) ? Response.noContent().build()
                : error(Response.Status.NOT_FOUND, check + " is not acknowledged");
    }

    @ServerExceptionMapper
    public Response refused(NoSuchElementException unknown) {
        return error(Response.Status.NOT_FOUND, unknown.getMessage());
    }

    @ServerExceptionMapper
    public Response refused(IllegalStateException notAFinding) {
        return error(Response.Status.CONFLICT, notAFinding.getMessage());
    }

    @ServerExceptionMapper
    public Response refused(IllegalArgumentException reason) {
        return error(Response.Status.BAD_REQUEST, reason.getMessage());
    }

    private static String actor(SecurityContext security) {
        return security.getUserPrincipal() == null ? ADMIN_ACTOR : ADMIN_ACTOR + ":" + security.getUserPrincipal().getName();
    }

    private static Response error(Response.Status status, String message) {
        return Response.status(status).entity(Map.of("error", message)).build();
    }
}
