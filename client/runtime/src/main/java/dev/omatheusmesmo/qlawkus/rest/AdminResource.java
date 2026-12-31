package dev.omatheusmesmo.qlawkus.rest;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.cognition.EpisodicConsolidatorJob;
import dev.omatheusmesmo.qlawkus.cognition.MemoryAdminService;
import dev.omatheusmesmo.qlawkus.cognition.MemoryCurationJob;
import dev.omatheusmesmo.qlawkus.cognition.MemoryReviewJob;
import dev.omatheusmesmo.qlawkus.cognition.review.ContradictionDecisions;
import dev.omatheusmesmo.qlawkus.dto.Contradiction;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.dto.JournalSummary;
import dev.omatheusmesmo.qlawkus.dto.MemorySummary;
import dev.omatheusmesmo.qlawkus.dto.UpdateFactRequest;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.store.FactQuery;
import dev.omatheusmesmo.qlawkus.store.FactUpdate;
import io.quarkus.logging.Log;
import io.quarkus.security.Authenticated;

@Path("/api/admin/memory")
@Authenticated
public class AdminResource {

    private static final int MAX_CONTRADICTIONS = 200;

    private final MemoryAdminService adminService;
    private final MemoryReviewJob memoryReviewJob;
    private final MemoryCurationJob memoryCurationJob;
    private final EpisodicConsolidatorJob episodicConsolidatorJob;
    private final ContradictionDecisions contradictions;

    @Inject
    public AdminResource(MemoryAdminService adminService, MemoryReviewJob memoryReviewJob, MemoryCurationJob memoryCurationJob,
            EpisodicConsolidatorJob episodicConsolidatorJob, ContradictionDecisions contradictions) {
        this.adminService = adminService;
        this.memoryReviewJob = memoryReviewJob;
        this.memoryCurationJob = memoryCurationJob;
        this.episodicConsolidatorJob = episodicConsolidatorJob;
        this.contradictions = contradictions;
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

    @GET
    @Path("/facts")
    public Response listFacts(@QueryParam("page") @DefaultValue("0") int page,
            @QueryParam("size") @DefaultValue("" + FactQuery.DEFAULT_SIZE) int size, @QueryParam("text") String text,
            @QueryParam("source") String source) {
        FactQuery query;
        try {
            query = new FactQuery(page, size, text, source);
        } catch (IllegalArgumentException e) {
            return error(Response.Status.BAD_REQUEST, e.getMessage());
        }
        return Response.ok(adminService.listFacts(query)).build();
    }

    @GET
    @Path("/facts/{id}")
    public Response fact(@PathParam("id") String id) {
        return adminService.fact(id).map(fact -> Response.ok(fact).build()).orElseGet(AdminResource::noSuchFact);
    }

    @PUT
    @Path("/facts/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response updateFact(@PathParam("id") String id, UpdateFactRequest request) {
        return update(id, request == null ? null : request.content());
    }

    /** Form-encoded variant of {@link #updateFact}, for the console's HTMX form. */
    @PUT
    @Path("/facts/{id}")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public Response updateFactForm(@PathParam("id") String id, @FormParam("content") String content) {
        return update(id, content);
    }

    private Response update(String id, String content) {
        try {
            return switch (adminService.updateFact(id, content)) {
                case FactUpdate.Updated(FactView fact) -> Response.ok(fact).build();
                case FactUpdate.Unchanged(FactView fact) -> Response.ok(fact).build();
                case FactUpdate.NotFound() -> noSuchFact();
                case FactUpdate.Duplicate(String other) -> error(Response.Status.CONFLICT,
                        Map.of("error", "Another fact says this already", "id", other));
                case FactUpdate.Uncorrectable() -> error(Response.Status.CONFLICT,
                        "A journal or a transcript is a record of what happened and is not corrected");
            };
        } catch (IllegalArgumentException refused) {
            return error(Response.Status.BAD_REQUEST, Map.of("error", refused.getMessage(), "field", "content"));
        } catch (RuntimeException failure) {
            Log.warnf("Could not correct a fact, which stays as it was (%s)", Problems.describe(failure));
            return error(Response.Status.SERVICE_UNAVAILABLE,
                    "The fact was not changed, try again later (" + Problems.describe(failure) + ")");
        }
    }

    @DELETE
    @Path("/facts/{id}")
    public Response deleteFact(@PathParam("id") String id) {
        return adminService.deleteFact(id) ? Response.noContent().build() : noSuchFact();
    }

    @GET
    @Path("/contradictions")
    public List<Contradiction> listContradictions() {
        return contradictions.open(MAX_CONTRADICTIONS);
    }

    /** Keeps the first fact and forgets the other one. */
    @POST
    @Path("/contradictions/{id}/{other}/keep")
    public Response keepFact(@PathParam("id") String id, @PathParam("other") String other) {
        return contradictions.keep(id, other) ? Response.noContent().build() : noSuchContradiction();
    }

    /** Keeps both facts, which are then not reported together again. */
    @POST
    @Path("/contradictions/{id}/{other}/keep-both")
    public Response keepBothFacts(@PathParam("id") String id, @PathParam("other") String other) {
        return contradictions.keepBoth(id, other) ? Response.noContent().build() : noSuchContradiction();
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

        return error(Response.Status.BAD_REQUEST, "Specify source, includeJournals=true, or all=true");
    }

    private static Response noSuchContradiction() {
        return error(Response.Status.NOT_FOUND, "These two facts are no longer waiting for a decision");
    }

    private static Response noSuchFact() {
        return error(Response.Status.NOT_FOUND, "No fact with that id");
    }

    private static Response error(Response.Status status, String message) {
        return error(status, Map.of("error", message));
    }

    private static Response error(Response.Status status, Map<String, String> body) {
        return Response.status(status).type(MediaType.APPLICATION_JSON).entity(body).build();
    }
}
