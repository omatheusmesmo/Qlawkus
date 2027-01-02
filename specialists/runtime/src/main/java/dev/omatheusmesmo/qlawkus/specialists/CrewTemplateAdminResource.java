package dev.omatheusmesmo.qlawkus.specialists;

import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import com.fasterxml.jackson.annotation.JsonAlias;

import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;
import io.quarkus.runtime.annotations.RegisterForReflection;
import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import io.smallrye.common.annotation.Blocking;

/**
 * Authenticated owner REST endpoints for managing saved crew templates and confirming model-proposed drafts.
 */
@Path("/api/admin/crew-templates")
@Authenticated
@Blocking
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class CrewTemplateAdminResource {

    private final CrewTemplateService templates;
    private final SecurityIdentity identity;
    private final AdminAuthConfig admin;

    public CrewTemplateAdminResource(CrewTemplateService templates, SecurityIdentity identity, AdminAuthConfig admin) {
        this.templates = templates;
        this.identity = identity;
        this.admin = admin;
    }

    @GET
    public Response list() {
        requireOwner();
        return uncached(new TemplatesView(templates.views(), templates.models()));
    }

    @GET
    @Path("/{id}")
    public Response get(@PathParam("id") String id) {
        requireOwner();
        return uncached(templates.view(id));
    }

    @POST
    public Response create(@NotNull TemplateRequest request) {
        requireOwner();
        CrewTemplate created = templates.create(request.toInput());
        return Response.status(Response.Status.CREATED)
                .entity(CrewTemplateView.of(created, CrewTemplateView.Origin.OWNER)).build();
    }

    @PUT
    @Path("/{id}")
    public CrewTemplateView update(@PathParam("id") String id, @NotNull TemplateRequest request) {
        requireOwner();
        return CrewTemplateView.of(templates.update(id, request.toInput()), CrewTemplateView.Origin.OWNER);
    }

    @POST
    @Path("/{id}/confirm")
    public CrewTemplateView confirm(@PathParam("id") String id) {
        requireOwner();
        return CrewTemplateView.of(templates.confirm(id), CrewTemplateView.Origin.OWNER);
    }

    @DELETE
    @Path("/{id}")
    public Response delete(@PathParam("id") String id) {
        requireOwner();
        templates.delete(id);
        return Response.noContent().build();
    }

    @ServerExceptionMapper
    public Response templateProblem(SpecialistProblem failure) {
        return Response.status(failure.status()).entity(Map.of("error", failure.getMessage())).build();
    }

    private static Response uncached(Object body) {
        return Response.ok(body).header("Cache-Control", "private, no-store").build();
    }

    private void requireOwner() {
        if (!admin.username().equals(identity.getPrincipal().getName())) {
            throw new ForbiddenException();
        }
    }

    @RegisterForReflection
    record TemplatesView(List<CrewTemplateView> templates, List<SpecialistsConfig.Tier> models) {
    }

    @RegisterForReflection
    record TemplateRequest(String id, String title, List<TaskRequest> tasks, List<String> placeholders,
            Boolean confirmed, Boolean unattended) {

        CrewTemplateService.TemplateInput toInput() {
            List<CrewTemplateService.TaskInput> mapped = tasks == null ? null
                    : tasks.stream()
                            .map(task -> task == null ? null
                                    : new CrewTemplateService.TaskInput(task.name(), task.brief(), task.access(),
                                            task.tools(), task.model(), task.after(),
                                            Boolean.TRUE.equals(task.requiresSuccess()), task.worktree(),
                                            task.specialist()))
                            .toList();
            return new CrewTemplateService.TemplateInput(id, title, mapped, placeholders, confirmed, unattended);
        }
    }

    @RegisterForReflection
    record TaskRequest(String name, String brief, String access, List<String> tools, String model, List<String> after,
            @JsonAlias("requires-success") Boolean requiresSuccess, String worktree, String specialist) {
    }
}
