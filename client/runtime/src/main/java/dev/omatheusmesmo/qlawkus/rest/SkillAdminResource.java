package dev.omatheusmesmo.qlawkus.rest;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.cognition.SkillAdminService;
import dev.omatheusmesmo.qlawkus.cognition.SkillCurationJob;
import dev.omatheusmesmo.qlawkus.cognition.SkillLifecycleJob;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import io.quarkus.security.Authenticated;

@Path("/api/admin/skills")
@Authenticated
public class SkillAdminResource {

    private final SkillAdminService adminService;
    private final SkillCurationJob curationJob;
    private final SkillLifecycleJob lifecycleJob;

    @Inject
    public SkillAdminResource(SkillAdminService adminService, SkillCurationJob curationJob, SkillLifecycleJob lifecycleJob) {
        this.adminService = adminService;
        this.curationJob = curationJob;
        this.lifecycleJob = lifecycleJob;
    }

    @GET
    public List<SkillInfo> list() {
        return adminService.listSkills();
    }

    @GET
    @Path("/{name}")
    public Response get(@PathParam("name") String name) {
        return adminService.getSkill(name)
                .map(skill -> Response.ok(skill).build())
                .orElseGet(() -> Response.status(Response.Status.NOT_FOUND).build());
    }

    @DELETE
    @Path("/{name}")
    public Response delete(@PathParam("name") String name) {
        return adminService.deleteSkill(name)
                ? Response.noContent().build()
                : Response.status(Response.Status.NOT_FOUND).build();
    }

    @POST
    @Path("/curate")
    public Response curate() {
        return Response.ok(Map.of("proposed", curationJob.curateNow())).build();
    }

    @POST
    @Path("/lifecycle")
    public Response lifecycle() {
        return Response.ok(lifecycleJob.sweepNow()).build();
    }

    /** Lets a proposed skill into the index. */
    @POST
    @Path("/{name}/accept")
    public Response accept(@PathParam("name") String name) {
        return adminService.accept(name)
                ? Response.noContent().build()
                : Response.status(Response.Status.NOT_FOUND).build();
    }

    /** Takes a skill out of the index, or puts it back with {@code archived=false}. */
    @POST
    @Path("/{name}/archive")
    public Response archive(@PathParam("name") String name,
            @QueryParam("archived") @DefaultValue("true") boolean archived) {
        return adminService.setArchived(name, archived)
                ? Response.noContent().build()
                : Response.status(Response.Status.NOT_FOUND).build();
    }

    @POST
    @Path("/{name}/pin")
    public Response pin(@PathParam("name") String name,
            @QueryParam("pinned") @DefaultValue("true") boolean pinned) {
        return adminService.setPinned(name, pinned)
                ? Response.ok(Map.of("name", name, "pinned", pinned)).build()
                : Response.status(Response.Status.NOT_FOUND).build();
    }
}
