package dev.omatheusmesmo.qlawkus.rest;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;

import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.dto.ApprovalView;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import io.quarkus.security.Authenticated;

/**
 * The owner's view of the approval queue. Inspection, the two decisions, and the two review actions
 * are the only operations: there is deliberately no endpoint that runs a tool by name, so a decision
 * can only release a call the owner already saw recorded. A successful decision answers 204 and the
 * record is read back with GET; a refused one answers 409 and an unknown id 404, both with an
 * {@code error} message. Every endpoint is {@code @Authenticated}; the model has no route to any of them.
 *
 * <p>
 * An approval with {@code grant=true} also creates a temporary grant for the tool in the conversation of the
 * request, when {@link PermissionService} allows one.
 */
@Path("/api/admin/approvals")
@Authenticated
public class ApprovalAdminResource {

    private static final String ADMIN_ACTOR = "admin-api";

    private final ApprovalService approvals;
    private final PermissionService permissions;

    @Inject
    public ApprovalAdminResource(ApprovalService approvals, PermissionService permissions) {
        this.approvals = approvals;
        this.permissions = permissions;
    }

    @GET
    public List<ApprovalView> list() {
        return approvals.list().stream().map(ApprovalView::summary).toList();
    }

    @GET
    @Path("{id}")
    public Response get(@PathParam("id") String id) {
        if (!ApprovalRequest.isValidId(id)) {
            return error(Response.Status.BAD_REQUEST, "Approval ids are 32 lower-case hex characters");
        }
        Optional<ApprovalRequest> found = approvals.find(id);
        return found.isPresent()
                ? Response.ok(ApprovalView.detail(found.get())).build()
                : error(Response.Status.NOT_FOUND, "No approval request with that id");
    }

    @POST
    @Path("{id}/approve")
    public Response approve(@PathParam("id") String id, @QueryParam("grant") boolean grant,
            @Context SecurityContext security) {
        return finish(id, security, actor -> approve(id, actor, grant));
    }

    @POST
    @Path("{id}/deny")
    public Response deny(@PathParam("id") String id, @Context SecurityContext security) {
        return finish(id, security, actor -> approvals.deny(id, actor));
    }

    @POST
    @Path("{id}/close")
    public Response close(@PathParam("id") String id, @Context SecurityContext security) {
        return review(id, security, true);
    }

    @POST
    @Path("{id}/rerun")
    public Response rerun(@PathParam("id") String id, @Context SecurityContext security) {
        return review(id, security, false);
    }

    private ApprovalService.Decision approve(String id, String actor, boolean grant) {
        ApprovalService.Decision decision = approvals.approve(id, actor);
        if (decision.accepted() && grant) {
            ApprovalRequest request = decision.request();
            permissions.grant(request.toolName(), request.memoryId(), PermissionService.Actor.admin(actor), id);
        }
        return decision;
    }

    private Response review(String id, SecurityContext security, boolean close) {
        return finish(id, security, actor -> close ? approvals.close(id, actor) : approvals.runAgain(id, actor));
    }

    private Response finish(String id, SecurityContext security, Function<String, ApprovalService.Decision> action) {
        if (!ApprovalRequest.isValidId(id)) {
            return error(Response.Status.BAD_REQUEST, "Approval ids are 32 lower-case hex characters");
        }
        String actor = security.getUserPrincipal() == null
                ? ADMIN_ACTOR
                : ADMIN_ACTOR + ":" + security.getUserPrincipal().getName();
        ApprovalService.Decision decision = action.apply(actor);
        if (decision.request() == null) {
            return error(Response.Status.NOT_FOUND, decision.message());
        }
        if (!decision.accepted()) {
            return error(Response.Status.CONFLICT, decision.message());
        }
        return Response.noContent().build();
    }

    private static Response error(Response.Status status, String message) {
        return Response.status(status).entity(Map.of("error", message)).build();
    }
}
