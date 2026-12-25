package dev.omatheusmesmo.qlawkus.rest;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.cognition.EpisodicConsolidatorJob;
import dev.omatheusmesmo.qlawkus.cognition.MemoryAdminService;
import dev.omatheusmesmo.qlawkus.cognition.MemoryCurationJob;
import dev.omatheusmesmo.qlawkus.cognition.MemoryReviewJob;
import dev.omatheusmesmo.qlawkus.dto.JournalSummary;
import dev.omatheusmesmo.qlawkus.dto.MemorySummary;
import io.quarkus.security.Authenticated;

@Path("/api/admin/memory")
@Authenticated
public class AdminResource {

    private final MemoryAdminService adminService;
    private final MemoryReviewJob memoryReviewJob;
    private final MemoryCurationJob memoryCurationJob;
    private final EpisodicConsolidatorJob episodicConsolidatorJob;

    @Inject
    public AdminResource(MemoryAdminService adminService, MemoryReviewJob memoryReviewJob, MemoryCurationJob memoryCurationJob,
            EpisodicConsolidatorJob episodicConsolidatorJob) {
        this.adminService = adminService;
        this.memoryReviewJob = memoryReviewJob;
        this.memoryCurationJob = memoryCurationJob;
        this.episodicConsolidatorJob = episodicConsolidatorJob;
    }

    @POST
    @Path("/review")
    public Response review() {
        long removed = memoryReviewJob.reviewNow();
        return Response.ok(Map.of("removedDuplicates", removed)).build();
    }

    @POST
    @Path("/curate")
    public Response curate() {
        boolean refreshed = memoryCurationJob.curateProfile();
        return Response.ok(Map.of("profileRefreshed", refreshed)).build();
    }

    @POST
    @Path("/consolidate")
    public Response consolidate() {
        episodicConsolidatorJob.consolidateNow();
        return Response.accepted().build();
    }

    @GET
    public MemorySummary list() {
        return adminService.getMemorySummary();
    }

    @GET
    @Path("/journals")
    public List<JournalSummary> listJournals() {
        return adminService.listJournals();
    }

    @DELETE
    public Response purge(
            @QueryParam("source") String source,
            @QueryParam("includeJournals") Boolean includeJournals,
            @QueryParam("all") Boolean purgeAll) {
        if (purgeAll != null && purgeAll) {
            adminService.purgeAllMemory();
            return Response.noContent().build();
        }

        if (source != null) {
            long deleted = adminService.purgeEmbeddingsBySource(source);
            return Response.ok(Map.of("deleted", deleted)).build();
        }

        if (includeJournals != null && includeJournals) {
            long deleted = adminService.purgeJournals();
            return Response.ok(Map.of("deleted", deleted)).build();
        }

        return Response.status(Response.Status.BAD_REQUEST)
                .entity(Map.of("error", "Specify source, includeJournals=true, or all=true"))
                .build();
    }
}
